#!/usr/bin/env bash
# Rebuilds the Persian word list, half-space map, typo-fix table, real-word table and next-word table (work package D1), in order.
# Corpus files are Leipzig Corpora Collection downloads (CC BY 4.0), kept outside the repository:
#   https://downloads.wortschatz-leipzig.de/corpora/<name>.tar.gz
# Usage: ./build.sh <folder with the four .tar.gz files>   (needs python3; about an hour, mostly nextwords.py)
set -euo pipefail
corpora=$1
cd "$(dirname "$0")"
assets=../../../../../../mirza/src/main/assets
before=$(mktemp)
# The list and half-space map before D1 (1e031e1): their words stay, their scores are floors, their pairs are kept.
git show 1e031e1:./../prebuilt/PersianPrebuild.xml > "$before"
git show 1e031e1:./$assets/persian_halfspace.tsv > $assets/persian_halfspace.tsv
python3 -I wordlist.py --keep "$before" --size 80000 \
  "$corpora/pes_community_2017.tar.gz=0.5" "$corpora/pes_wikipedia_2021_1M.tar.gz=0.25" \
  "$corpora/fas_newscrawl_2019_1M.tar.gz=0.2" "$corpora/fas_news_2019_100K.tar.gz=0.05"
python3 -I misspellings.py
python3 -I halfspace.py
python3 -I typofreq.py
python3 -I realwords.py "$corpora/pes_community_2017.tar.gz=0.5" "$corpora/pes_wikipedia_2021_1M.tar.gz=0.25" \
  "$corpora/fas_newscrawl_2019_1M.tar.gz=0.2" "$corpora/fas_news_2019_100K.tar.gz=0.05"
python3 -I nextwords.py "$corpora/pes_community_2017.tar.gz" "$corpora/pes_wikipedia_2021_1M.tar.gz"
python3 -I misspellings.py # again: the new next-word table
rm -f "$before"
# The typing bench's test sentences must not be in these corpora: ../../../../../../scripts/typing_bench/build_testset.py --check
