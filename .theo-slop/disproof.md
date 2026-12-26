# Stage 2 independent review

Pinned commit `ca3a9eecca29ef8edf4e397d75378bcc0347e57b`

**4 survived / 3 disproved / 0 vetoed**

Reviewed all six Stage 1 files and traced callers and tests. Used Java 21, Clojure 1.12.8, Cheshire 6.2.1 and babashka.cli 0.12.92. Maven resolution failed, so the focused harness supplied throwing clj-http.client vars for tests to rebind. The API, task, output and core suites passed 29 tests and 205 assertions both normally and with the S2-S4 counterexamples together (numeric gid for S3). These were in-memory substitutions. No full make test or benchmark rerun.

All 40 runtime public vars and argument lists matched api-surface.before.txt. Keep every signature and preserve downstream output shapes. S2-S4 are verified test defects. Current production payloads were correct in the reviewed paths.

## S1 (survived) Missing profile hides recovery instructions

`src/conao3/casana/cmd/attachments.clj:41-46`

config/load-config returns nil for an absent file. With an empty home, link-github-pr-cmd threw NullPointerException when seq forced remove with a nil predicate. core/run returned 1 and printed "Error: Could not complete the command." for attachments link-github-pr --task 111 --url https://github.com/a/b/pull/1. An empty map instead reaches the configure hint. core_test.clj:205-225 supplies both keys and cannot catch this. Handle absence before filtering and verify the diagnostic before any HTTP call.

## S2 (survived) A skipped clear passes the test

`test/conao3/casana/cmd/tasks_test.clj:127-136`

README.md:96 promises clearing. tasks.clj:166-182 currently resolves the field and sends nil. Skipping update-cmd for GitHub= passed because the untouched atom and an absent key both yield nil. The adjacent nonempty test still exercises its own PUT. Capture the write and compare ["/tasks/1" {:custom_fields {"cf1" nil}}] so omission and null differ.

## S3 (survived) The JSON assertion accepts invalid or altered data

`test/conao3/casana/output_test.clj:64-71`

A truncated [{"gid":"1","name":"Task A" passed display-json-test. core_test.clj:78,129 checks parsed lists and caught unwrapping a singleton comment. Those fixtures lack named rows. Converting gid strings to numbers on named collection rows still passed all four suites. display-one has a separate JSON branch. Decode the complete document and compare the vector including string IDs.

## S4 (survived) The POST test misses misplaced fields

`test/conao3/casana/api_test.clj:36-42`

api.clj:168-183 serializes {:data body} for POST and PUT. Moving name to the root alongside an empty data object passed both POST checks, including the separate new task substring check. Task creation tests stub post! above serialization or ignore the HTTP body. Assert the decoded request equals {:data {:name "task"}}.

## S5 (disproved) Distinct public output contracts

`src/conao3/casana/output.clj:88-101`

display handles collections while display-one wraps one item only for text and table. With [:gid] and nil, text emitted zero bytes versus "-\n" respectively. JSON must preserve the original shape for list commands, task detail and display-status. A common dispatch would still need that distinction. No demonstrated defect or measurable gain justifies changing either function.

## S6 (disproved) Matching queries serve different commands

`src/conao3/casana/cmd/attachments.clj:15-18`, `src/conao3/casana/cmd/tasks.clj:57-59`

attachments/list-cmd uses --task and outputs four columns. tasks/get-cmd uses --gid, embeds attachments in JSON, prints names and URLs in table mode and skips the request for text. tasks_test.clj:175-180 guards the skip. api/list! already shares pagination. The matching projection alone gives no reason to couple these callers or add an export.

## S7 (disproved) Repeated escaping falls below the speed threshold

`src/conao3/casana/output.clj:35-47,60-65`

Counting cell-str calls confirmed four for one two-column row. Recomputing A/B from all 12 pairs in 10wh.md gives a 1.3490x median and 1.1673x third-smallest ratio. Only four pairs reach 1.5x. The candidate also changes padding, retains every rendered cell and bypasses rows-seq normalization for single maps. Neither the combined change nor caching alone has a verified 1.5x win.

## Timing and CI

No victim sleeps found. Preserve api.clj:77 for Retry-After and interruption handling. Rate-limit tests replace pause! and check waits and retry limits. No deterministic sleep savings.

Reject the separate ci-wins.md lead for now. One cold and one warm dependency preparation differ by 6.988 seconds locally. Neither measures Actions cache transfer or end-to-end verify time. Workflow tags match actions.lock. No workflow or lock changes needed.
