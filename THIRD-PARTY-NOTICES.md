# Third-party notices

## Shortest Path (routing data and map codec)

The walkable-tile map (`collision-map.zip`), the transport tables (`transports/*.tsv`) and the list
of spirit tree patches (`spirit-tree-patches.tsv`) under `src/main/resources/com/slayersuite/route/`,
and the map decoding in `WorldMap.java`, come from the Shortest Path RuneLite plugin by Skretzo and
contributors, https://github.com/Skretzo/shortest-path, taken at the commit recorded in
`SOURCE_COMMIT` and refreshed with `tools/sync-route-data.sh`.
The mooring points in `src/main/resources/com/slayersuite/data/moorings.tsv`, each with the tile you step off onto
and the game's dock id, come from the same plugin's `sailing/moorings.tsv` at commit
a78c5f96b05ef324cde17b7f50d3c63ef8aeca59.
They are used under the BSD 2-Clause License reproduced below.

The tables and the patch list are upstream's files as they are. The map is upstream's file without
its sea and sailing layers, which the routes do not read. `transports/extra-transports.tsv` is not
upstream's: it is this plugin's own.

Upstream's `LICENSE` file leaves the copyright line as the licence template's placeholder. The
project's authors are named in its place below; the rest is upstream's text word for word.

```
BSD 2-Clause License

Copyright (c) Skretzo and the Shortest Path contributors
All rights reserved.

Redistribution and use in source and binary forms, with or without
modification, are permitted provided that the following conditions are met:

1. Redistributions of source code must retain the above copyright notice, this
   list of conditions and the following disclaimer.

2. Redistributions in binary form must reproduce the above copyright notice,
   this list of conditions and the following disclaimer in the documentation
   and/or other materials provided with the distribution.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE
FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR
SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER
CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY,
OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
```

The map and the transport tables describe Old School RuneScape, which is the property of Jagex Ltd.

## Plugin icon

`icon.png` and `src/main/resources/com/slayersuite/icon.png` show the inventory sprite of the TzKal slayer
helmet from Old School RuneScape, taken from the Old School RuneScape Wiki
(https://oldschool.runescape.wiki/w/File:Tzkal_slayer_helmet.png). The sprite is Jagex Ltd.'s artwork; the
soft edge behind it was added here. It is the only piece of the game's artwork in the repository.
