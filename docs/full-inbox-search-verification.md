# Full-inbox search verification checklist

This checklist is a release gate for the future explicit **Search full inbox** feature tracked by issue #10. It does not describe functionality currently available in MailShelf. The current app's search filters only headers already loaded in the session.

## Required behavior before enabling the feature

- Search must be an explicit user action, not a network request on each keystroke.
- Keep local filtering of loaded headers separate from server-side full-inbox search results.
- Support sender and subject criteria, with optional date and unread filters. Document the exact IMAP search semantics and escaping/encoding behavior used by the implementation.
- Support one selected account and multiple selected accounts, with bounded concurrency, cancellation, timeouts and per-account progress/failure state.
- Search results must use stable identity: account address + UIDVALIDITY + UID. Never identify messages by UID alone.
- Bound both each network search window and the number of returned headers. Do not materialize an unbounded set of matching messages. If the requested search cannot be completed within the configured bound, report that it is partial and explain how to narrow it.
- A query change, account change, cancellation, removed account or re-added account must invalidate late results from the old request.
- Opening a result may fetch its plain-text body on demand. Search and opening must not set the IMAP Seen flag or otherwise mutate mailbox state.

## Deterministic fake-IMAP test matrix

| Scenario | Expected result |
|---|---|
| Match exists older than the 200-header browsing cap | Search can return it without first loading preceding headers |
| Same UID in two accounts | Both results remain distinct |
| UIDVALIDITY changes during paging | Old-page results are rejected; user is asked to rerun |
| Message expunged between search and open | Result is reported unavailable; no stale body is shown |
| Empty result for one account | Explicit successful empty state, not a failure |
| One account fails in a multi-account search | Other account results remain visible; partial failure is identified |
| Rapid query change | Earlier query results cannot replace newer results |
| Cancel during a blocking IMAP operation | No late result is published after cancellation; UI explains that the underlying call may finish before interruption |
| Unicode sender/subject | Query encoding and matching are verified with deterministic fixtures |
| Unread-only search | Returned unread state is consistent with the server response |
| Search and open result | No Seen flag is set; verify with a follow-up read-only flag fetch |
| Very large synthetic mailbox | Window size, result cap, concurrency and retained memory stay within documented bounds |

## Manual Gmail/device verification

Perform only with an eligible test account and explicit user consent. Never place credentials in CI, logs, issue comments or screenshots.

- [ ] Create or identify a test message older than the recent 200-header window with a unique sender/subject token.
- [ ] Confirm local search does not find it before full-inbox search.
- [ ] Run explicit full-inbox search for the token and confirm the older message appears.
- [ ] Repeat with sender, subject, date range and unread criteria; record exact semantics and any Gmail-specific limitations.
- [ ] Repeat across two accounts containing the same UID value and confirm both account identities are retained.
- [ ] Open a result and confirm it remains unread in Gmail.
- [ ] Change query and account while a search is running; confirm old results are discarded.
- [ ] Cancel a search and confirm no late results are published.
- [ ] Record device model, Android version, app commit, test date, account count, mailbox size estimate, elapsed time, returned count and any partial/failure indicators.

## Release evidence

Attach sanitized test results and implementation commit to issue #10. Do not record email addresses, message subjects, sender names, message bodies, credentials or other personal mailbox content. Until these checks pass, describe full-inbox search as not implemented and real Gmail behavior as unverified.
