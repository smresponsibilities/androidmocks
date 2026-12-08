#!/usr/bin/env bash
# Generate review material only. Never copy generated trust into the source tree.
set -Eeuo pipefail
candidate="$(realpath "$1")"
out="$(realpath -m "$2")"
[[ -f "$candidate/settings.gradle.kts" && -x "$candidate/gradlew" ]]
[[ "$candidate" != "$(pwd -P)" && "$out" != "$candidate" && "$out" != "$candidate/"* ]]
mkdir -p "$out"
root="$(pwd -P)"
cd "$candidate"
# Same candidate override rules and actual tasks as the release build.
args=(--no-daemon -I scripts/build-classpath-remediation.init.gradle -I scripts/utp-candidate.init.gradle
  -I scripts/lock-classpath-candidate.init.gradle -Dandroidmocks.utp.patch=true
  -Dandroidmocks.utp.resolveArtifacts=true)
tasks=(:core-model:test :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
  :app:assembleRelease :app:bundleRelease :app:lintDebug :app:lintRelease :app:writeUtpCandidateGraphs :buildEnvironment)
./gradlew "${args[@]}" "-Dandroidmocks.utp.output=$out/generated-graphs.json" \
  --write-locks --write-verification-metadata sha256 "${tasks[@]}" 2>&1 | tee "$out/generate.log"
python3 "$root/scripts/check_lock_candidate.py" "$candidate" "$out/generated-graphs.json" | tee "$out/structure.txt"
# Save exact files, then re-resolve with normal verification, not write mode.
for file in gradle/verification-metadata.xml buildscript-gradle.lockfile app/gradle.lockfile core-model/gradle.lockfile; do
  test -s "$file"
  install -D -m 0644 "$file" "$out/$file"
done
./gradlew "${args[@]}" "-Dandroidmocks.utp.output=$out/replayed-graphs.json" \
  --dependency-verification strict --rerun-tasks --no-build-cache "${tasks[@]}" 2>&1 | tee "$out/replay.log"
cmp "$out/generated-graphs.json" "$out/replayed-graphs.json"
for file in gradle/verification-metadata.xml buildscript-gradle.lockfile app/gradle.lockfile core-model/gradle.lockfile; do
  cmp "$file" "$out/$file"
done
python3 "$root/scripts/check_lock_candidate.py" "$candidate" "$out/replayed-graphs.json"
(cd "$out" && sha256sum gradle/verification-metadata.xml buildscript-gradle.lockfile app/gradle.lockfile core-model/gradle.lockfile generated-graphs.json replayed-graphs.json > SHA256SUMS && sha256sum -c SHA256SUMS)
printf '%s\n' 'CANDIDATE ONLY: generated checksums are not independent provenance or a release approval.' > "$out/README.txt"
