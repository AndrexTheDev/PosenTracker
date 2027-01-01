#!/usr/bin/env python3
"""Verify 16 KB ELF alignment of 64-bit native libs inside APK/AAB archives.

For every lib/arm64-v8a/*.so and lib/x86_64/*.so entry, all PT_LOAD program
headers must have p_align >= 0x4000 (16384) so the library loads on 16 KB
page-size kernels (Android 15+ ARM64). Pure stdlib — no Android SDK needed.

Usage: check_elf_alignment.py <apk-or-aab> [<more> ...]
Exit code 0 = all checks pass, 1 = misalignment found, 2 = usage error.
"""

import struct
import sys
import zipfile

CHECKED_ABIS = ("arm64-v8a", "x86_64")
MIN_ALIGN = 0x4000


def elf_alignment_errors(data: bytes) -> list:
    """Return a list of alignment problems for one ELF64 blob ([] = OK)."""
    if len(data) < 64 or data[:4] != b"\x7fELF":
        return ["not an ELF file"]
    if data[4] != 2:  # EI_CLASS: 2 = ELF64
        return ["not ELF64 (64-bit ABIs must ship ELF64)"]
    # ELF64 header: e_phoff @32 (Q), e_phentsize @54 (H), e_phnum @56 (H)
    e_phoff = struct.unpack_from("<Q", data, 32)[0]
    e_phentsize, e_phnum = struct.unpack_from("<HH", data, 54)
    if e_phentsize < 56:
        return [f"implausible e_phentsize={e_phentsize}"]
    errors = []
    for i in range(e_phnum):
        off = e_phoff + i * e_phentsize
        if off + 56 > len(data):
            errors.append("program header table truncated")
            break
        p_type = struct.unpack_from("<I", data, off)[0]
        if p_type != 1:  # PT_LOAD
            continue
        # Elf64_Phdr: p_type(4) p_flags(4) p_offset(8) p_vaddr(8) p_paddr(8)
        #             p_filesz(8) p_memsz(8) p_align(8)  -> p_align at +48
        p_align = struct.unpack_from("<Q", data, off + 48)[0]
        if p_align < MIN_ALIGN:
            errors.append(f"PT_LOAD #{i} p_align={p_align:#x} < {MIN_ALIGN:#x}")
    return errors


def check_archive(path: str) -> list:
    """Return [(entry, [errors...]), ...] for misaligned entries in an APK/AAB."""
    failures = []
    try:
        archive = zipfile.ZipFile(path)
    except (OSError, zipfile.BadZipFile) as exc:
        return [(path, [f"cannot open archive: {exc}"])]
    with archive:
        for name in archive.namelist():
            parts = name.split("/")
            if len(parts) != 3 or parts[0] != "lib":
                continue
            abi, lib = parts[1], parts[2]
            if abi not in CHECKED_ABIS or not lib.endswith(".so"):
                continue
            errors = elf_alignment_errors(archive.read(name))
            if errors:
                failures.append((name, errors))
    return failures


def main(argv) -> int:
    if len(argv) < 2:
        print(__doc__.strip())
        return 2
    bad = False
    for path in argv[1:]:
        failures = check_archive(path)
        if failures:
            bad = True
            for name, errors in failures:
                print(f"FAIL {path}!{name}: {'; '.join(errors)}")
        else:
            print(f"OK {path}: all 64-bit .so LOAD segments >= 16KB aligned")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
