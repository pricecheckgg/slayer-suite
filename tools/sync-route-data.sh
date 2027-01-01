#!/usr/bin/env bash
# Refreshes the routing data (walkable-tile map, transport tables and spirit tree patch list)
# from the Shortest Path plugin, https://github.com/Skretzo/shortest-path (BSD 2-Clause, see
# THIRD-PARTY-NOTICES.md), at a pinned commit. Pass a full commit hash to move the pin.
#
# Upstream names its tables in transport-types.tsv. The tables bundled here are checked against
# that list, so a table that was renamed or split stops the sync. Its collision-map.zip also holds
# sea and sailing layers in folders. Routes do not use them, so only the region entries are kept.
# Everything is fetched and checked in a temporary folder first: a failed sync leaves the bundled
# data as it was.
#
# The transport reader takes columns by header name and leaves out of routes any row it cannot
# check. TransportTableTest fails on such rows, so a changed layout shows up as a failing test,
# not as a silently wrong route. Run the tests after every sync.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
DEST="$ROOT/src/main/resources/com/slayersuite/route"
COMMIT="${1:-$(cat "$DEST/SOURCE_COMMIT")}"
BASE="https://raw.githubusercontent.com/Skretzo/shortest-path/$COMMIT/src/main/resources"

fail()
{
	echo "sync-route-data: $*" >&2
	exit 1
}

[[ "$COMMIT" =~ ^[0-9a-f]{40}$ ]] || fail "'$COMMIT' is not a full commit hash"
for tool in curl unzip zip; do
	command -v "$tool" > /dev/null || fail "$tool is needed"
done

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
mkdir "$TMP/transports"

fetch()
{
	curl -fsSL "$BASE/$1" -o "$TMP/$1" || fail "could not fetch $1 at $COMMIT"
}

# Upstream's kind, the table bundled for it, and the radius in tiles within which upstream counts
# a boarding tile and a landing tile as one stop. Transport.Kind.sameStop() holds the same radii.
BUNDLED="TRANSPORT transports -
AGILITY_SHORTCUT agility_shortcuts -
BOAT boats -
SHIP ships -
CHARTER_SHIP charter_ships -
TELEPORTATION_PORTAL teleportation_portals -
TELEPORTATION_LEVER teleportation_levers -
SPIRIT_TREE spirit_trees 5
FAIRY_RING fairy_rings 6
GNOME_GLIDER gnome_gliders 6
MAGIC_MUSHTREE magic_mushtrees 5
QUETZAL quetzals 5"

# Kinds upstream has that are not bundled. The plugin keeps its own list of teleports, league rows
# need a league world, and sailing needs the player's own boat. A kind in neither list is new
# upstream, and the script says so.
SKIPPED="GRAPPLE_SHORTCUT CANOE HOT_AIR_BALLOON MAGIC_CARPET MINECART QUETZAL_WHISTLE SAILING
SEASONAL_TRANSPORTS TELEPORTATION_BOX TELEPORTATION_ITEM TELEPORTATION_TABLET TELEPORTATION_MINIGAME
TELEPORTATION_PORTAL_POH TELEPORTATION_SPELL TELEPORTATION_SPELL_HOME WILDERNESS_OBELISK"

fetch transport-types.tsv
known=" $(echo "$BUNDLED" | awk '{ print $1 }' | tr '\n' ' ')$(echo "$SKIPPED" | tr '\n' ' ') "
for kind in $(awk -F'\t' 'NR > 1 && $1 != "" && $1 !~ /^#/ { print $1 }' "$TMP/transport-types.tsv"); do
	case "$known" in
		*" $kind "*) ;;
		*) echo "note: upstream has a kind this script does not know, not bundled: $kind" ;;
	esac
done

while read -r kind table radius; do
	listed="$(awk -F'\t' -v kind="$kind" '$1 == kind { print $2 " " ($5 == "" ? "-" : $5) }' "$TMP/transport-types.tsv")"
	[ "$listed" = "/transports/$table.tsv $radius" ] \
		|| fail "$kind: upstream lists '$listed' (table and radius), expected '/transports/$table.tsv $radius'"
	fetch "transports/$table.tsv"
	head -1 "$TMP/transports/$table.tsv" | tr '\t' '\n' | sed 's/^# *//' > "$TMP/header"
	grep -qx "Origin" "$TMP/header" && grep -qx "Destination" "$TMP/header" || fail "$table.tsv: unexpected header"
done <<< "$BUNDLED"

# the farming patches a spirit tree can grow in: the reader leaves those trees out of routes
fetch spirit-tree-patches.tsv
head -1 "$TMP/spirit-tree-patches.tsv" | tr '\t' '\n' > "$TMP/header"
for column in x1 y1 x2 y2; do
	grep -qx "$column" "$TMP/header" || fail "spirit-tree-patches.tsv: unexpected header"
done

# the map: region entries are named X_Y, everything in a folder is a layer for upstream's sailing
fetch collision-map.zip
unzip -Z1 "$TMP/collision-map.zip" > "$TMP/entries"
if grep -q '/' "$TMP/entries"; then
	zip -q -d "$TMP/collision-map.zip" '*/*'
	unzip -Z1 "$TMP/collision-map.zip" > "$TMP/entries"
fi
stray="$(grep -v -E -c '^[0-9]+_[0-9]+$' "$TMP/entries" || true)"
[ "$stray" -eq 0 ] || fail "collision-map.zip: $stray entries are neither regions nor in a folder"
regions="$(grep -c '' "$TMP/entries" || true)"
[ "$regions" -gt 2000 ] || fail "collision-map.zip: only $regions regions"

cp "$TMP/collision-map.zip" "$DEST/collision-map.zip"
cp "$TMP/spirit-tree-patches.tsv" "$DEST/spirit-tree-patches.tsv"
while read -r kind table radius; do
	cp "$TMP/transports/$table.tsv" "$DEST/transports/$table.tsv"
done <<< "$BUNDLED"
# extra-transports.tsv is ours and is never overwritten
echo "$COMMIT" > "$DEST/SOURCE_COMMIT"
echo "routing data at $COMMIT: $regions regions, $(echo "$BUNDLED" | grep -c '') tables"
