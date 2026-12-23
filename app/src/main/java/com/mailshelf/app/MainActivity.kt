package com.mailshelf.app

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.isSystemInDarkTheme
import kotlinx.coroutines.*
import java.text.DateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val vault = Vault(applicationContext)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize()) { Shelf(vault) }
            }
        }
    }
}

@Composable
private fun Shelf(vault: Vault) {
    val scope = rememberCoroutineScope()
    var accounts by remember { mutableStateOf(emptyList<Account>()) }
    // A removed/re-added address is a new account incarnation; reject its old in-flight results.
    var accountGenerations by remember { mutableStateOf(emptyMap<String, Long>()) }
    var messages by remember { mutableStateOf(emptyList<MailItem>()) }
    var staleAccounts by remember { mutableStateOf(emptySet<String>()) }
    var lastRefreshAt by remember { mutableStateOf(emptyMap<String, Long>()) }
    var failedAccounts by remember { mutableStateOf(emptySet<String>()) }
    var exhausted by remember { mutableStateOf(emptySet<String>()) }
    var busy by remember { mutableStateOf(false) }
    var refreshJob by remember { mutableStateOf<Job?>(null) }
    var cancellingRefresh by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Loading accounts…") }
    var vaultReady by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var unreadOnly by remember { mutableStateOf(false) }
    var staleOnly by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    var add by remember { mutableStateOf(false) }
    var manage by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf<Account?>(null) }
    var rename by remember { mutableStateOf<Account?>(null) }
    var groupAccount by remember { mutableStateOf<Account?>(null) }
    var selectedGroup by remember { mutableStateOf<String?>(null) }
    var groupMenuExpanded by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf<MailItem?>(null) }
    var body by remember { mutableStateOf("") }
    var bodyJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(vault) {
        try {
            accounts = withContext(Dispatchers.IO) { vault.accounts() }
            vaultReady = true
            status = if (accounts.isEmpty()) "Add your first Gmail account." else "Ready. Tap Refresh to load recent messages."
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { status = "Could not unlock local vault. Existing data has not been overwritten." }
    }

    fun refresh(accountEmails: Set<String>? = null) {
        if (busy || !vaultReady) return
        val snapshot = if (accountEmails == null) accounts else accounts.filter { it.email in accountEmails }
        val requestGenerations = snapshot.associate { it.email to (accountGenerations[it.email] ?: 0L) }
        if (snapshot.isEmpty()) { status = "Add an account first."; return }
        busy = true
        cancellingRefresh = false
        refreshJob = scope.launch {
            val failedInRun = mutableListOf<String>()
            var completed = 0
            try {
                for (batch in InboxLogic.refreshBatches(snapshot)) {
                    val outcomes = coroutineScope {
                        batch.map { a -> async(Dispatchers.IO) {
                            try { Gmail.recent(a.email, vault.password(a.email)) }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { null }
                        } }.awaitAll()
                    }
                    val accountOutcomes = batch.zip(outcomes).associate { (account, outcome) ->
                        account.email to outcome
                    }.let {
                        InboxLogic.activeRefreshOutcomes(
                            it,
                            accounts.map { account -> account.email }.toSet(),
                            requestGenerations,
                            accountGenerations
                        )
                    }
                    for ((email, outcome) in accountOutcomes) {
                        if (outcome == null) failedInRun.add(email)
                        else lastRefreshAt = lastRefreshAt + (email to System.currentTimeMillis())
                    }
                    failedAccounts = InboxLogic.mergeFailedAccounts(failedAccounts, accountOutcomes)
                    exhausted = exhausted - accountOutcomes.filterValues { it != null }.keys
                    val refreshedEmails = accountOutcomes.keys
                    staleAccounts = (staleAccounts - refreshedEmails) +
                        accountOutcomes.filterValues { it == null }.keys
                    completed += batch.size
                    messages = InboxLogic.mergeRefresh(messages, accountOutcomes)
                    status = "Refreshed $completed / ${snapshot.size} accounts${InboxLogic.accountFailureSummary(failedInRun)}"
                }
                status = "${messages.size} recent messages${InboxLogic.accountFailureSummary(failedInRun)}"
            } catch (e: CancellationException) {
                status = "Refresh cancelled. Completed account results were retained."
                throw e
            } finally {
                busy = false
                refreshJob = null
                cancellingRefresh = false
            }
        }
    }
    fun loadOlder(account: String) {
        if (busy || !vaultReady || accounts.none { it.email == account } || !InboxLogic.canLoadOlder(messages, account, exhausted, staleAccounts)) return
        val anchor = InboxLogic.oldest(messages, account) ?: return
        val requestGeneration = accountGenerations[account] ?: 0L
        val limit = InboxLogic.remainingCapacity(messages, account)
        if (limit == 0) return
        busy = true
        status = "Loading older messages…"
        scope.launch {
            try {
                val page = withContext(Dispatchers.IO) {
                    Gmail.older(anchor, vault.password(account), limit)
                }
                if (!InboxLogic.isCurrentAccountIncarnation(
                        account, requestGeneration, accounts.map { it.email }.toSet(), accountGenerations
                    )) return@launch
                val accepted = InboxLogic.validatedOlderPage(anchor, page, limit)
                if (accepted == null) {
                    staleAccounts = staleAccounts + account
                    status = "Unexpected inbox page. Refresh before loading older messages."
                    return@launch
                }
                messages = InboxLogic.merge(messages, accepted)
                if (accepted.size < limit) exhausted = exhausted + account
                status = if (accepted.isEmpty()) "No older inbox messages." else "Loaded ${accepted.size} older messages."
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { status = "Could not load older messages. Refresh if the inbox changed." }
            finally { busy = false }
        }
    }
    fun closeMessage() {
        bodyJob?.cancel()
        opened = null
        body = ""
    }
    fun openMessage(item: MailItem) {
        if (accounts.none { it.email == item.email }) return
        val requestGeneration = accountGenerations[item.email] ?: 0L
        bodyJob?.cancel()
        opened = item
        body = "Loading message…"
        bodyJob = scope.launch {
            try {
                val content = withContext(Dispatchers.IO) { Gmail.body(item, vault.password(item.email)) }
                if (opened?.key == item.key && InboxLogic.isCurrentAccountIncarnation(
                        item.email, requestGeneration, accounts.map { it.email }.toSet(), accountGenerations
                    )) body = content
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                if (opened?.key == item.key && InboxLogic.isCurrentAccountIncarnation(
                        item.email, requestGeneration, accounts.map { it.email }.toSet(), accountGenerations
                    )) body = "Unable to load this message. Refresh and try again."
            }
        }
    }
    BackHandler(opened != null) { closeMessage() }
    if (opened != null) {
        val item = opened!!
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp)) {
            TextButton(onClick = { closeMessage() }) { Text("Back to inbox") }
            Text(item.subject, style = MaterialTheme.typography.headlineSmall)
            Text(item.sender, style = MaterialTheme.typography.bodyMedium)
            Text(item.email, style = MaterialTheme.typography.labelMedium)
            HorizontalDivider(Modifier.padding(vertical = 12.dp))
            LazyColumn(Modifier.weight(1f)) { item { Text(body) } }
        }
    } else {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(12.dp))
            Text("MailShelf", style = MaterialTheme.typography.headlineLarge)
            Text("${accounts.size} connected accounts · Read only", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { add = true }, enabled = vaultReady && !busy) { Text("Add account") }
                OutlinedButton(onClick = { manage = true }, enabled = vaultReady && !busy) { Text("Accounts") }
                TextButton(onClick = { refresh() }, enabled = vaultReady && !busy) { Text("Refresh") }
            }
            if (refreshJob?.isActive == true) {
                Row {
                    TextButton(onClick = {
                        cancellingRefresh = true
                        status = "Cancelling after the current network request…"
                        refreshJob?.cancel()
                    }, enabled = !cancellingRefresh) {
                        Text(if (cancellingRefresh) "Cancelling…" else "Cancel refresh")
                    }
                }
            }
            if (selected != null || selectedGroup != null || failedAccounts.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    selected?.let { account ->
                        TextButton(onClick = { refresh(setOf(account)) }, enabled = vaultReady && !busy) {
                            Text("Refresh selected")
                        }
                    }
                    selectedGroup?.let { group ->
                        val groupEmails = InboxLogic.groupEmails(accounts, group)
                        TextButton(onClick = { refresh(groupEmails) }, enabled = vaultReady && !busy && groupEmails.isNotEmpty()) {
                            Text("Refresh group")
                        }
                    }
                    if (failedAccounts.isNotEmpty()) {
                        TextButton(onClick = { refresh(failedAccounts) }, enabled = vaultReady && !busy) {
                            Text("Retry failed (${failedAccounts.size})")
                        }
                    }
                }
            }
            OutlinedTextField(query, { query = it }, label = { Text("Search loaded sender or subject") },
                modifier = Modifier.fillMaxWidth(), singleLine = true)
            Row {
                Checkbox(checked = unreadOnly, onCheckedChange = { unreadOnly = it })
                Text("Unread only", modifier = Modifier.clickable { unreadOnly = !unreadOnly })
                Checkbox(checked = staleOnly, onCheckedChange = { staleOnly = it })
                Text("Stale only", modifier = Modifier.clickable { staleOnly = !staleOnly })
            }
            val groups = accounts.map { it.group }.filter { it.isNotBlank() }.distinct().sorted()
            Box {
                TextButton(onClick = { groupMenuExpanded = true }) {
                    Text("Group: " + (selectedGroup ?: "All"))
                }
                DropdownMenu(expanded = groupMenuExpanded, onDismissRequest = { groupMenuExpanded = false }) {
                    DropdownMenuItem(text = { Text("All groups") }, onClick = {
                        selectedGroup = null
                        groupMenuExpanded = false
                    })
                    groups.forEach { group ->
                        DropdownMenuItem(text = { Text(group) }, onClick = {
                            selectedGroup = group
                            selected = null
                            groupMenuExpanded = false
                        })
                    }
                }
            }
            TextButton(onClick = { manage = true }, enabled = !busy) {
                Text("Showing: " + (accounts.find { it.email == selected }?.label ?: selectedGroup ?: "All inboxes"))
            }
            selected?.let { account ->
                val loaded = messages.count { it.email == account }
                val canLoad = InboxLogic.canLoadOlder(messages, account, exhausted, staleAccounts)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("$loaded loaded", modifier = Modifier.align(androidx.compose.ui.Alignment.CenterVertically),
                        style = MaterialTheme.typography.labelMedium)
                    TextButton(onClick = { loadOlder(account) }, enabled = !busy && canLoad) {
                        Text(when {
                            account in staleAccounts -> "Refresh before loading older"
                            account in exhausted -> "End of inbox"
                            loaded >= InboxLogic.MAX_LOADED_PER_ACCOUNT -> "Session limit reached"
                            else -> "Load older"
                        })
                    }
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(status, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 8.dp))
            val includedAccounts = selectedGroup?.let { group ->
                InboxLogic.groupEmails(accounts, group)
            }
            val filtered = remember(messages, selected, query, unreadOnly, staleOnly, staleAccounts, selectedGroup, accounts) {
                InboxLogic.filter(messages, selected, query, unreadOnly, staleOnly, staleAccounts, includedAccounts)
            }
            LazyColumn(Modifier.weight(1f)) {
                if (filtered.isEmpty()) item { Text(InboxLogic.emptyMessage(unreadOnly, query, staleOnly), modifier = Modifier.padding(16.dp)) }
                items(filtered, key = { it.key }) { m ->
                    ListItem(
                        headlineContent = { Text(InboxLogic.displaySubject(m, m.email in staleAccounts), maxLines = 2) },
                        supportingContent = {
                            val label = accounts.find { it.email == m.email }?.label ?: m.email
                            val refreshedAt = lastRefreshAt[m.email]
                            val refreshLabel = refreshedAt?.let {
                                "Last refreshed " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.getDefault()).format(Date(it))
                            }
                            Text(listOfNotNull(m.sender, label, refreshLabel).joinToString("\n"), maxLines = 3)
                        },
                        trailingContent = { Text(if (m.time > 0) DateFormat.getDateInstance(DateFormat.SHORT).format(Date(m.time)) else "") },
                        modifier = Modifier.fillMaxWidth().then(Modifier.clickable { openMessage(m) })
                    )
                    HorizontalDivider()
                }
            }
        }
    }

    if (add) {
        var email by remember { mutableStateOf("") }
        var label by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        var error by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { if (!busy) add = false },
            title = { Text("Connect Gmail") },
            text = {
                Column {
                    Text("Use a Google app password, not your normal password. Enable 2-Step Verification first.")
                    OutlinedTextField(email, { email = it }, label = { Text("Gmail address") }, singleLine = true,
                        enabled = !busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                    OutlinedTextField(label, { label = it }, label = { Text("Account name (optional)") }, singleLine = true, enabled = !busy)
                    OutlinedTextField(password, { password = it }, label = { Text("App password") }, singleLine = true,
                        enabled = !busy, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    val address = email.trim().lowercase(Locale.ROOT)
                    val secret = password.filterNot { it.isWhitespace() }
                    if (!android.util.Patterns.EMAIL_ADDRESS.matcher(address).matches() || secret.length != 16) {
                        error = "Enter a valid email and 16-character app password."
                    } else {
                        val a = Account(address, label.trim().ifEmpty { address })
                        busy = true
                        error = ""
                        scope.launch {
                            try {
                                accounts = withContext(Dispatchers.IO) {
                                    Gmail.verify(a.email, secret)
                                    vault.put(a, secret)
                                    vault.accounts()
                                }
                                accountGenerations = accountGenerations + (a.email to ((accountGenerations[a.email] ?: 0L) + 1L))
                                password = ""
                                add = false
                                status = "Account connected. Tap Refresh."
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { error = "Connection or storage failed. Check app password eligibility and network." }
                            finally { busy = false }
                        }
                    }
                }) { Text("Connect") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { add = false }) { Text("Cancel") } })
    }
    if (manage) {
        var accountSearch by remember { mutableStateOf("") }
        val visibleAccounts = InboxLogic.filterAccounts(accounts, accountSearch)
        AlertDialog(onDismissRequest = { manage = false },
            title = { Text("Accounts") },
            text = {
                Column(Modifier.heightIn(max = 440.dp)) {
                    OutlinedTextField(
                        value = accountSearch,
                        onValueChange = { accountSearch = it },
                        label = { Text("Search accounts") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(InboxLogic.accountCountSummary(visibleAccounts.size, accounts.size),
                        style = MaterialTheme.typography.labelSmall)
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        item { TextButton(onClick = { selected = null; selectedGroup = null; manage = false }) { Text("All inboxes") } }
                        if (visibleAccounts.isEmpty()) {
                            item { Text("No accounts match your search.", modifier = Modifier.padding(12.dp)) }
                        }
                        items(visibleAccounts, key = { it.email }) { a ->
                            ListItem(headlineContent = { Text(a.label) }, supportingContent = {
                                Text(a.email + (if (a.group.isNotBlank()) "\n" + a.group else "") +
                                    "\n" + InboxLogic.accountRefreshStatus(a.email, messages, lastRefreshAt, staleAccounts))
                            },
                                trailingContent = {
                                    Row {
                                        TextButton(onClick = { manage = false; refresh(setOf(a.email)) }, enabled = !busy && vaultReady) {
                                            Text(if (a.email in staleAccounts) "Retry" else "Refresh")
                                        }
                                        TextButton(onClick = { groupAccount = a; manage = false }) { Text("Group") }
                                        TextButton(onClick = { rename = a; manage = false }) { Text("Rename") }
                                        TextButton(onClick = { remove = a; manage = false }) { Text("Remove") }
                                    }
                                },
                                modifier = Modifier.clickable { selected = a.email; selectedGroup = null; manage = false })
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { manage = false }) { Text("Close") } })
    }
    rename?.let { account ->
        var label by remember(account.email) { mutableStateOf(account.label) }
        var error by remember(account.email) { mutableStateOf("") }
        AlertDialog(onDismissRequest = { if (!busy) rename = null }, title = { Text("Rename account") },
            text = {
                Column {
                    Text(account.email, style = MaterialTheme.typography.labelMedium)
                    OutlinedTextField(label, { label = it }, label = { Text("Account name") }, singleLine = true,
                        enabled = !busy, modifier = Modifier.fillMaxWidth())
                    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                val newLabel = label.trim()
                if (newLabel.isEmpty()) {
                    error = "Enter an account name."
                } else {
                    busy = true
                    error = ""
                    scope.launch {
                        try {
                            accounts = withContext(Dispatchers.IO) {
                                vault.updateLabel(account.email, newLabel)
                                vault.accounts()
                            }
                            status = "Account name updated."
                            rename = null
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { error = "Could not update account name. Existing credentials were kept."; }
                        finally { busy = false }
                    }
                }
            }) { Text("Save") } },
            dismissButton = { TextButton(enabled = !busy, onClick = { rename = null }) { Text("Cancel") } })
    }
    remove?.let { a ->
        AlertDialog(onDismissRequest = { if (!busy) remove = null }, title = { Text("Remove account?") },
            text = { Text("Remove ${a.email} from MailShelf only. Gmail messages will not be deleted.") },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    try {
                        accounts = withContext(Dispatchers.IO) { vault.remove(a.email); vault.accounts() }
                        accountGenerations = accountGenerations + (a.email to ((accountGenerations[a.email] ?: 0L) + 1L))
                        if (opened?.email == a.email) closeMessage()
                        messages = messages.filterNot { it.email == a.email }
                        staleAccounts = staleAccounts - a.email
                        lastRefreshAt = lastRefreshAt - a.email
                        failedAccounts = failedAccounts - a.email
                        exhausted = exhausted - a.email
                        if (selected == a.email) selected = null
                        selectedGroup = InboxLogic.activeGroup(accounts, selectedGroup)
                        status = "Account removed."
                        remove = null
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { status = "Could not remove account."; remove = null }
                    finally { busy = false }
                }
            }) { Text("Remove") } },
            dismissButton = { TextButton(enabled = !busy, onClick = { remove = null }) { Text("Cancel") } })
    }
    groupAccount?.let { account ->
        var group by remember(account.email) { mutableStateOf(account.group) }
        var error by remember(account.email) { mutableStateOf("") }
        AlertDialog(onDismissRequest = { if (!busy) groupAccount = null },
            title = { Text("Set account group") },
            text = {
                Column {
                    Text(account.email, style = MaterialTheme.typography.labelMedium)
                    OutlinedTextField(
                        value = group,
                        onValueChange = { group = it },
                        label = { Text("Group (optional)") },
                        supportingText = { Text("For example: Work or Personal. Leave blank to clear.") },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = { TextButton(enabled = !busy, onClick = {
                busy = true
                error = ""
                scope.launch {
                    try {
                        accounts = withContext(Dispatchers.IO) {
                            vault.updateGroup(account.email, group)
                            vault.accounts()
                        }
                        if (selectedGroup != null && accounts.none { it.group == selectedGroup }) {
                            selectedGroup = null
                        }
                        status = "Account group updated."
                        groupAccount = null
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { error = "Could not update account group. Credentials were kept." }
                    finally { busy = false }
                }
            }) { Text("Save") } },
            dismissButton = { TextButton(enabled = !busy, onClick = { groupAccount = null }) { Text("Cancel") } })
    }
}
