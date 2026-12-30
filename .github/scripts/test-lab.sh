#!/usr/bin/env bash
# app/src/androidTest in Firebase Test Lab, on virtual devices only (2 of the day's 10). The key comes in TESTLAB_KEY and is
# never printed; neither is the account's address (this repository's logs are public).
set -euo pipefail
# gcloud's own errors name the account.
hide() { sed -uE 's/[A-Za-z0-9._-]+@[A-Za-z0-9.-]+/[account]/g'; }
mkdir -p out
[ -n "${TESTLAB_KEY:-}" ] || { echo "::error::The secret TESTLAB_SERVICE_ACCOUNT_JSON is not set"; exit 1; }
KEY=$(mktemp); trap 'rm -f "$KEY"' EXIT
printf '%s' "$TESTLAB_KEY" > "$KEY"; unset TESTLAB_KEY
python3 -c 'import json,sys; sys.exit(json.load(open(sys.argv[1])).get("type") != "service_account")' "$KEY" 2>/dev/null \
  || { echo "::error::TESTLAB_SERVICE_ACCOUNT_JSON is not a service account key (JSON)"; exit 1; }
gcloud auth activate-service-account --key-file="$KEY" --quiet >/dev/null 2>&1 || { echo "::error::Google refused the key"; exit 1; }
gcloud config set project dg-sync-data --quiet >/dev/null 2>&1

# What is left of the day's runs, by the script all the sessions use (dg-apps, pinned).
curl -sSfL https://raw.githubusercontent.com/dhammagift/dg-apps/61cdd4422bbd88410898d8d33445a6acbf02cbac/tools/testlab-usage.sh -o /tmp/usage.sh \
  && bash /tmp/usage.sh 2>&1 | hide || echo "::warning::could not read today's Test Lab usage"

DIR="notapp-${GITHUB_RUN_ID:-local}-${GITHUB_RUN_ATTEMPT:-1}"
rc=0
gcloud firebase test android run --quiet --type instrumentation \
  --app debug/app-debug.apk --test androidTest/debug/app-debug-androidTest.apk \
  --device model=MediumPhone.arm,version=34,locale=en,orientation=portrait \
  --device model=MediumTablet.arm,version=34,locale=ru,orientation=portrait \
  --timeout 5m --results-dir "$DIR" --results-history-name "Not App" \
  --directories-to-pull=/sdcard/Android/data/gift.dhamma.noapp/files/shots 2>&1 | hide | tee out/gcloud.txt || rc=$?
BUCKET=$(grep -oE 'test-lab-[a-z0-9-]+' out/gcloud.txt | head -1 || true)
[ -z "$BUCKET" ] || gcloud storage cp -r "gs://$BUCKET/$DIR/*" out/ >/dev/null 2>&1 || echo "::warning::results stayed in the bucket"
rm -f out/*.apk
exit $rc
