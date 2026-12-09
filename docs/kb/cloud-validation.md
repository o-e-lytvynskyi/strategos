# Cloud-only validation snapshots

Use this page only when publishing or repairing a development snapshot whose required builds or tests run in cloud CI. Ordinary local runs and read-only reviews follow their normal procedures. Follow the applicable project and user authorization for every action.

## Roles and authorization

The lead owns the commit tree and push. A runner may execute or monitor CI while source edits remain read-only. Follow the assigned role profile and existing user authorization; a cloud-only restriction does not itself grant or require blanket push approval. If automatic review rejects an action, do not route around it. Gather read-only evidence of authorization and scope, prepare a reviewable local diff, and retry only when new evidence addresses the rejection; otherwise report that host approval is required.

## Select the exact candidate

Build the candidate with a temporary `GIT_INDEX_FILE`; keep the source tree immutable during selection. Choose one explicit strategy:

- Stage `HEAD` plus all current claimed-work source, data, Gradle, UI and documentation changes; or
- Start from a strict regression base and stage an exact allowlist.

Before publishing a red baseline, assert that `Registry` and `Runtime` blobs remain at their pre-fix versions and that new services are absent from the baseline. Check for stale root files that were not selected. Preserve root `HEAD` and index; append validation references only when authorized. Do not reuse an older script whose UI exclusions do not match the current candidate.

## Interpret evidence

A documented metadata ABI/schema shim may be present in a red baseline only when the documented behavior remains pre-fix and older regressions stay preserved. Tests must exercise the actual matched behavior and include XML evidence; compilation, HTTP 429, registration, and zero tests do not establish the reported behavior. A producer that formats a patch establishes a patch artifact, not an exact SHA verdict. Apply literal expected hunks, do not guess patch direction, integrate without overwriting newer files, then run normal gates against the exact source.

Keep the existing top-level Gradle invalid-CPU guard. Record no test metrics when no tests executed, and count all failures. For GameTests, account for global rejection before filtering; use unique solo/performance batches and run every after-batch hook. Batches beginning with `map_` require `runGameTestSlow`, even when a name filter is supplied. Use the actual generated test IDs.

Propose screenshot goldens from the scenario's `diff/candidates` directory, which contains the comparator's normalized frames. The raw `out` screenshots are visual evidence at native resolution, not interchangeable golden inputs. In setup run [47572599424](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47572599424), the state hash and tick matched, but all five comparisons stopped before computing NMSE because native 1280×720 goldens were paired with 640×360 candidates. Correct the proposed files through the existing normalization output; retain the threshold, masks and raw evidence.

## Dependencies and bounded repair

A Maven 429 may be avoided with the default same-branch warm cache; an optional alias curl guard is acceptable only after read-only provenance establishes the need. Existing formatter-cache consumers require a successful same-branch producer and SHA checks; never relax that requirement. Repair by changing the strategy within a bounded scope, not by retrying until green.

Treat a client-only dependency-cache producer as incomplete for unit tests unless its archive demonstrably supports Gradle resolution, not merely contains dependency POM/JAR/descriptor files. Before offline/full-CI use, inspect exact missing coordinates and cache logs; a successful restore followed by Maven 429 during `core:test` compilation proves the client cache is insufficient. Producer [47555963370](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47555963370) compiled successfully and archived JUnit POM/JAR/descriptors, but offline verify [47557199989](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47557199989) at `0f4b98` failed before tests because `testRuntimeClasspath` could not resolve launcher 1.14.4 and Jupiter engine 5.14.4. A bounded producer must explicitly resolve `core` `testRuntimeClasspath` and `jmhRuntimeClasspath`, plus `mod` `testRuntimeClasspath`, `archTestRuntimeClasspath`, `devtoolsRuntimeClasspath`, and `gametestRuntimeClasspath`; then rerun those same six resolutions offline before packaging only `modules-2` through existing bounded-restore validation. Runtime producer [47557746918](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47557746918) failed because the init script also ran in the included build without core/mod projects; guard that build boundary. A no-execution producer never establishes full-test GREEN: require a successful same-branch run for the verified source SHA; do not blindly retry or relax cache guards.

The completed replacement producer [47569386261](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47569386261), source `6427f837`, compiled all required source sets, checked both formatters, and resolved all six configurations online and offline before packaging. The earlier producer named above is historical, not a pending run.

Those six configurations still do not cover dependencies added by every run-task model. Consumer [47570222238](https://github.com/o-e-lytvynskyi/strategos/actions/runs/47570222238) passed all 3,324 core tests, then stopped before mod tests while configuring `runGameTestServer`: offline resolution lacked `net.neoforged:DevLaunch:1.0.2`. In that case, retain the verified bounded cache and allow ordinary online resolution for server-task invocations; preserve every test and threshold. Do not repeat the same offline invocation or claim the full gate passed.

For new payloads, update the engine-surface inventory and architecture catalogue; for serverbound types also update the canonical fuzz corpus and ingress fixture as exact sets. Use committed seed fixtures through the existing named seed APIs.

## Evidence ledger

Record the source SHA, exact command, exit code, XML test counts and failures, completed step, and date. Distinguish a source SHA from a workflow-only successor. A prior green run does not establish validation for a newer WIP candidate.

## Artifact retrieval and source compilation

- Match Spotless's full Java pipeline in standalone formatting diagnostics. Palantir's command-line formatter can break a type-use annotation onto another line; the project's `formatAnnotations()` step puts it back beside the return type. Run both steps before taking the validation snapshot. The cloud Spotless task remains the acceptance check.

- GitHub API requests require a `User-Agent` header. For authenticated artifact downloads, follow the authenticated GET that returns HTTP 302, then fetch the unchanged redirect URL in a separate client without forwarding the authorization header. Do not decode or re-encode the signed URL, and do not log it or the token.
- Before applying a generated formatting or balance patch, preserve its exact format and provenance hash, and verify the source snapshot it was generated from. Apply only the literal patch to the matching source.
- Before an expensive full suite, compile both changed Java source sets (GameTest and Devtools) to catch source-level errors early. This is a diagnostic step only; it does not replace or waive any required tests or gates.
