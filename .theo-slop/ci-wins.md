# CI execution time

## One opportunity for verify

Cache Maven dependencies with the existing actions/setup-java@v6.3.0 step using `cache: maven` and `cache-dependency-path: deps.edn`. Both test and build resolve dependencies through tools.deps. Include deps.edn explicitly because the project has no pom.xml.

| Codex Cloud VM, JDK 21, CLI 1.12.0.1530 | Wall seconds |
| --- | ---: |
| Empty Maven repository and no project classpath cache, `clojure -P -M:test` | 8.791 |
| Populated repository with classpath recomputed, `clojure -Sforce -P -M:test` | 1.803 |
| Gross difference per hit | 6.988 |

One local observation per condition excludes runner queue time, cache transfer and build-only dependencies. A hit saves time on this workload if restore overhead stays below 6.988 seconds. Measure restore and save costs on Actions before adoption. No workflow or lock changes.

## Workflow checks

The sole workflow, .github/workflows/ci.yml, cancels superseded runs per ref and caps verify at 15 minutes. Test, lint and uberjar each run once. All three actions use release tags matching actions.lock. No Nix or Cargo steps, single-job flags or explicit tool compilation.
