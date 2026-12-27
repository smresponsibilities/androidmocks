#!/usr/bin/env bash
# Reuse the expensive compatibility guest only when its code or native
# inputs change on a normal push. A missing comparison fails open to testing.
set -euo pipefail
before="${1:-}"
if [[ "$before" =~ ^[0-9a-f]{40}$ && "$before" != 0000000000000000000000000000000000000000 ]] &&
   { git cat-file -e "$before^{commit}" 2>/dev/null ||
     git fetch --no-tags --depth=1 origin "$before" >&2; }; then
  if git diff --quiet "$before" HEAD -- \
      .github/workflows/android.yml .github/workflows/studio-fast.yml \
      scripts/studio_page_size_scope.sh scripts/verify_emulator_page_size.sh \
      scripts/bounded_emulator_smoke.sh scripts/studio_push_acceptance.sh scripts/install_api26_apk.sh \
      scripts/studio_push_instrumentation.py scripts/check_16kb_alignment.py \
      app/build.gradle.kts app/gradle.lockfile gradle.properties gradle build.gradle.kts settings.gradle.kts \
      app/src/main app/src/androidTest; then
    echo 'page_size=false'
    exit 0
  fi
fi
echo 'page_size=true'
