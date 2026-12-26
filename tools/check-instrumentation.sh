#!/usr/bin/env bash
#
# Reads the output of `am instrument -r` and succeeds only if at least one test ran, every test that
# was announced finished as passed (skipped does not count), and the run reached its end.
#
#   tools/check-instrumentation.sh <output file>
set -euo pipefail

report=$1
count() { grep -cE "$1" "$report" || true; }

announced=$(sed -n 's/^INSTRUMENTATION_STATUS: numtests=\([0-9]*\)$/\1/p' "$report" | tail -1)
passed=$(count '^INSTRUMENTATION_STATUS_CODE: 0$')
# -1 error, -2 failure, -3 ignored, -4 assumption failed
other=$(count '^INSTRUMENTATION_STATUS_CODE: -[0-9]+$')
finished=$(count '^INSTRUMENTATION_CODE: -1$')
broken=$(count '^INSTRUMENTATION_(FAILED|ABORTED)|^INSTRUMENTATION_RESULT: shortMsg=|^FAILURES!!!')

echo "Instrumentation: ${announced:-0} announced, $passed passed, $other not passed"
if [ "${announced:-0}" -ge 1 ] && [ "$passed" -eq "${announced:-0}" ] && [ "$other" -eq 0 ] &&
  [ "$finished" -eq 1 ] && [ "$broken" -eq 0 ]; then
  exit 0
fi
echo "Instrumentation did not pass" >&2
exit 1
