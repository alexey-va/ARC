# Compile-only runtime API mirrors

`zauctionhouse-api-4.0.1.3.jar` contains only the public `api` package extracted
from the exact active zAuctionHouse runtime JAR. It is used only on the compile
classpath and is excluded from the ARC shadow JAR.

- Source: `https://github.com/GroupeZ-dev/zAuctionHouse`
- Version: `4.0.1.3`
- Active runtime SHA-256: `7599d78eddfbc3969e8f67c4dfe6dd27c34fb98dea0ef590bb0503d3b075c488`
- API mirror SHA-256: `564c13a1e1064dea4fec43f1cb8f1f51727446739430c23ad15c7d248b8aff06`
- License: MIT; see `LICENSE-zAuctionHouse.txt`

## Adapt

ARC compiles against `ru.ruscrafting.thirdparty:adapt-api:2.2.7-r4` from the
RusCrafting Maven repository. This is a set of type signatures for the public
surface used by the hook. The 2.2.7 Paper JAR loads part of that surface from
an embedded XZ archive, so the outer JAR alone cannot compile the integration.
Use the official plugin at runtime. Never ship either the stubs or a second
copy of the plugin inside ARC.

- [Source and license](https://github.com/VolmitSoftware/Adapt/tree/b44f483e6681d0c82e3a34d9af8a02816810bd41), GPL-3.0-or-later
- [Volmit release for 26.1.2–26.3](https://github.com/VolmitSoftware/Adapt/releases/tag/2.2.7-26.1.2-26.3)
- Plugin SHA-256 `b72fbb2b1247edc369bd145a50ffd5f7b4363000397ba5663be4608e5e3442fc`
- Inner runtime SHA-256 `9bdc345c44ef6d62032ea89c1cd4d1ef51c6ab032c866a3a3d36b7c8b6df6879`
- API SHA-256 `ffc2faf42b5dc5a01da6410256686687624177ce2ab11057f2ed8a227afa9648`

Revision 4 adds profile statistics, checkpoints and the XP curve to the
progression getters. The runtime remains Adapt 2.2.7.

To reproduce this mirror, use an empty scratch directory with the original
`Adapt-2.2.7.jar`, `LICENSE.md` from the tag and both files from
`scripts/adapt-api/`. Verify the plugin and inner archive hashes. Use Java 25
and ASM 9.9 on the classpath. The generator strips all implementations, private
fields and resources and adds the upstream license and notice.

```sh
unzip -p Adapt-2.2.7.jar META-INF/volmit/runtime.jar.xz | xz -dc > inspect-runtime.jar
java -cp "$ASM_JAR" AdaptSignatures.java
unzip -tq adapt-api-2.2.7-r4.jar
shasum -a 256 adapt-api-2.2.7-r4.jar
```
