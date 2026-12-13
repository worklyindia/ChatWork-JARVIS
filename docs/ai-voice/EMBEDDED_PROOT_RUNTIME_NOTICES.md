# Embedded Linux runtime notices

ChatWork's embedded ARM64 PRoot runtime is based on upstream oonid/pr:
https://github.com/oonid/pr/tree/4ee28730225dddce0d942f84fbc2ad9431a68241

The upstream Android Kotlin bridge and scripts are MIT-licensed. The native runtime includes:
- libproot.so: GPL-2.0-or-later; the combined binary is GPL-3.0-or-later because it links talloc (LGPL-3.0-or-later).
- libproot-loader.so: GPL-2.0-or-later.
- libpr-cli.so: GPL-3.0-or-later.

Preserve upstream copyright and license notices in distributions and provide the complete corresponding source and build materials as required by applicable GPL/LGPL terms. Do not redistribute modified native binaries without rebuilding them from the corresponding pinned source and reviewing source-offer obligations.