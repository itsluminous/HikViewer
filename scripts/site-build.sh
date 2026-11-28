#!/usr/bin/env bash
# Assembles the project website into one folder: site/ plus the README's own screenshots and
# badges, so neither is ever copied into site/. The Pages workflow (.github/workflows/pages.yml)
# runs it before upload; run it locally to preview the page. Usage:
#
#   scripts/site-build.sh [<out-dir>]      # default: _site (gitignored)
#   python3 -m http.server 8000 -b 127.0.0.1 -d _site
#
# <out-dir> is a relative path inside the repository. The script deletes and rebuilds it, so it
# refuses an absolute path, a path with "..", a path git tracks, and a folder that exists but was
# not made by this script (one without the .site-build marker file).
# It fails when site/index.html is missing or refers to a screenshot or badge that does not exist.
set -euo pipefail

cd "$(dirname "$0")/.."
OUT=${1:-_site}
OUT=${OUT%/}
MARKER=.site-build

refuse() { echo "refusing to build into '$OUT': $1" >&2; exit 1; }
case "$OUT" in
  ""|.|/*|-*) refuse "not a relative folder name" ;;
  ..|../*|*/..|*/../*) refuse "it leaves the repository" ;;
  site|site/*|docs|docs/*) refuse "it holds the page's sources" ;;
esac
[ -z "$(git ls-files -- "$OUT" | head -n 1)" ] || refuse "git tracks files there"
if [ -e "$OUT" ] && [ ! -f "$OUT/$MARKER" ]; then
  refuse "it exists and was not made by this script"
fi
[ -f site/index.html ] || { echo "site/index.html does not exist" >&2; exit 1; }

rm -rf -- "$OUT"
mkdir -p -- "$OUT"
: > "$OUT/$MARKER"
cp -R site/. "$OUT"/
cp -R docs/screenshots "$OUT"/screenshots
cp -R docs/badges "$OUT"/badges
rm -f -- "$OUT"/badges/README.md

missing=0
while IFS= read -r ref; do
  if [ ! -f "$OUT/$ref" ]; then
    echo "site/index.html refers to $ref, which does not exist" >&2
    missing=1
  fi
done < <(grep -oE '(screenshots|badges)/[A-Za-z0-9._-]+\.(jpe?g|png|webp|gif|svg)' site/index.html | sort -u)
[ "$missing" -eq 0 ] || exit 1

echo "Built $OUT/ ($(find "$OUT" -type f ! -name "$MARKER" | wc -l | tr -d ' ') files)"
