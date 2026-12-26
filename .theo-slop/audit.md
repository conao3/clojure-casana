# Stage 1 audit

All 12 src and 6 test files plus build.clj. The API snapshot lists the 40 public runtime vars with argument lists. Build tasks clean and uber are separate.

No unconditional passes, redundant pass-through wrappers, code-echo comments, dead legacy paths or fixed test sleeps identified. The no-dependencies test can fail through its throwing list stub. The only Thread/sleep honors Retry-After within a cumulative 30-second budget. Tests stub positive waits.

## 7 findings for independent review

### S1 Missing profile hides configuration guidance

bug | `src/conao3/casana/cmd/attachments.clj:41-46`

With load-config stubbed to return nil, link-github-pr-cmd throws NullPointerException when seq realizes (remove cfg ...). core/run prints a generic failure. Check for a missing profile before using the map as a predicate and test the diagnostic without network access.

### S2 Field clearing can pass without a write

weak assertion | `test/conao3/casana/cmd/tasks_test.clj:127-136`

The captured body starts as nil. get-in returns nil for a skipped PUT, an omitted key and an explicit null. Assert the captured custom_fields map equals {"cf1" nil} and verify the task path.

### S3 The JSON test accepts malformed output

weak assertion | `test/conao3/casana/output_test.clj:64-71`

The two substring checks accept a truncated document containing the key and task name. Parse the entire result and compare with the input vector.

### S4 The envelope test accepts misplaced data

weak assertion | `test/conao3/casana/api_test.clj:36-42`

A body with a top-level name and an empty data object passes the quoted key check. Decode the request and assert the nested task map.

### S5 Two format dispatches implement the same choices

duplicated logic | `src/conao3/casana/output.clj:88-101`

display and display-one repeat JSON, text and table selection. Preserve single-item wrapping for non-JSON output, including nil, if sharing the dispatch.

### S6 Two commands construct the same attachment query

duplicated logic | `src/conao3/casana/cmd/attachments.clj:15-18, src/conao3/casana/cmd/tasks.clj:57-59`

Both request /attachments with the same parent parameter and four fields. A shared query function could keep projections aligned. Preserve the text mode skip in tasks get.

### S7 Table output escapes each data cell twice

duplicated work | `src/conao3/casana/output.clj:35-47,60-65`

The width pass and the printing pass both call cell-str. The formatter also builds a format string per cell. Check output equivalence and retained heap before changing rendering.
