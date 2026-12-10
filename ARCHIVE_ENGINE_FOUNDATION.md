# U2MM Archive Engine Foundation

Branch: `archive-engine-foundation`

## Scope

This branch adds the first read-only ISO and archive-patching foundation. It does not yet add a user-facing "patch mod" workflow.

### Components

- `GameDirectoryResolver`: resolves the selected local SAF tree URI to a validated `Underground2` directory. The installer/controller now use this selected directory rather than silently hardcoding `/storage/emulated/0/Underground2`.
- `XdvdfsReader`: reads the Xbox XDVDFS volume descriptor and walks the directory tree. All file offsets are absolute ISO byte offsets. The ISO is opened read-only.
- `ZdirReader`: reads the verified 24-byte little-endian NFSU2 ZDIR records and locates a path by the uppercase backslash bStringHash.
- `SameLengthArchivePatcher`: copies an archive and patches a selected byte range only when every replacement has the same byte length. It refuses to overwrite its source or an existing output.
- `Nfsu2ArchiveModEngine`: joins the readers and patcher. It extracts ZDIR and the selected ZZDATA archive into a work directory, then stages the patched archive at `<workDirectory>/generated-mod/NFSUNDER/ZZDATAx.BIN`. It does not write to the ISO or the live game overlay.

## Important limitations

1. Only same-length byte replacements are supported. This preserves ZDIR offsets and file sizes.
2. The generated archive is staged, not yet registered in ModRepository or installed by ModController.
3. The engine expects the known NFSU2 layout with `NFSUNDER/ZDIR.BIN` and `NFSUNDER/ZZDATA0.BIN` through `ZZDATA9.BIN`.
4. A successful parser result is not proof that a game mod is compatible.
5. No PC car conversion, Unlimiter support, or variable-length archive repacking is implemented.

## Next validation

1. Build the debug APK in GitHub Actions.
2. On device, select the actual `Underground2` folder and verify the installer uses that location.
3. Add a small test harness or internal debug action to call `Nfsu2ArchiveModEngine.patchFile` with:
   - path: `LANGUAGES\\ENGLISH.BIN`
   - replacements: `Career` -> `U2MODS` and `CAREER` -> `U2MODS`
4. Compare the staged `ZZDATA5.BIN` behavior with the already successful Termux script.
5. Only after this succeeds, wire generated mod folders into the normal repository/controller lifecycle.

## Safety invariants

- Never open the source ISO in write mode.
- Never overwrite an existing archive or an existing manual overlay file.
- Never modify the game repository as part of this app work.
- Preserve the existing drift cheat in the game fork.
