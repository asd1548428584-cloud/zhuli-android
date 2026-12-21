#!/usr/bin/env python3
"""A0 16 KB 检查：APK 内每个 .so 的 ELF LOAD 段对齐 + ZIP 数据偏移合理性。

用法:
    python scripts/check-16kb.py app/build/outputs/apk/debug/app-debug.apk

检查内容:
  1) 每个 `lib/<abi>/*.so` 是合法 ELF；
  2) 所有 PT_LOAD 段的 p_align >= 16384；
  3) .so 在 APK 中必须未压缩且数据起始偏移按 16384 对齐（zipalign -P 16 的等价静态检查）。

退出码 0 表示全部通过；1 表示有未通过项。脚本不会修改 APK。
"""
from __future__ import annotations

import struct
import sys
import zipfile
from pathlib import Path

PAGE_16K = 16384
PT_LOAD = 1


def parse_load_alignments(blob: bytes) -> tuple[list[tuple[int, int, int]], str]:
    """返回 ([(p_offset, p_vaddr, p_align), ...], elf_class)。"""
    if len(blob) < 52 or blob[:4] != b"\x7fELF":
        raise ValueError("not an ELF file")
    ei_class = blob[4]
    ei_data = blob[5]
    if ei_data != 1:
        raise ValueError("not little-endian ELF")
    if ei_class == 2:  # ELF64
        if len(blob) < 64:
            raise ValueError("truncated ELF64 header")
        e_phoff = struct.unpack_from("<Q", blob, 32)[0]
        e_phentsize = struct.unpack_from("<H", blob, 54)[0]
        e_phnum = struct.unpack_from("<H", blob, 56)[0]
        loads = []
        for i in range(e_phnum):
            off = e_phoff + i * e_phentsize
            if off + 56 > len(blob):
                raise ValueError("program header outside file")
            p_type, _p_flags, p_offset, p_vaddr = struct.unpack_from("<IIQQ", blob, off)
            p_align = struct.unpack_from("<Q", blob, off + 48)[0]
            if p_type == PT_LOAD:
                loads.append((p_offset, p_vaddr, p_align))
        return loads, "ELF64"
    if ei_class == 1:  # ELF32
        if len(blob) < 52:
            raise ValueError("truncated ELF32 header")
        e_phoff = struct.unpack_from("<I", blob, 28)[0]
        e_phentsize = struct.unpack_from("<H", blob, 42)[0]
        e_phnum = struct.unpack_from("<H", blob, 44)[0]
        loads = []
        for i in range(e_phnum):
            off = e_phoff + i * e_phentsize
            if off + 32 > len(blob):
                raise ValueError("program header outside file")
            p_type, p_offset, p_vaddr = struct.unpack_from("<III", blob, off)
            p_align = struct.unpack_from("<I", blob, off + 28)[0]
            if p_type == PT_LOAD:
                loads.append((p_offset, p_vaddr, p_align))
        return loads, "ELF32"
    raise ValueError("unknown ELF class")


def check_apk(apk: Path) -> int:
    print(f"== APK: {apk}")
    if not apk.is_file():
        print("  FAIL: APK not found")
        return 1
    failures = 0
    checked = 0
    with zipfile.ZipFile(apk) as zf:
        for info in sorted(zf.infolist(), key=lambda x: x.filename):
            if not info.filename.endswith(".so"):
                continue
            checked += 1
            name = info.filename
            if not name.startswith("lib/"):
                print(f"  WARN: .so outside lib/: {name}")
            try:
                blob = zf.read(info)
                loads, elf_class = parse_load_alignments(blob)
            except Exception as exc:  # noqa: BLE001 - report exact static failure
                print(f"  FAIL: {name}: {exc}")
                failures += 1
                continue
            if not loads:
                print(f"  FAIL: {name}: no PT_LOAD segment")
                failures += 1
                continue
            if any(a < PAGE_16K for _, _, a in loads):
                print(f"  FAIL: {name}: LOAD align {[hex(a) for _, _, a in loads]} (< 16384)")
                failures += 1
            else:
                # ZIP 层：16 KB 页面兼容要求 .so 未压缩且数据起始页对齐。
                # ZipInfo.header_offset 指向该条目的本地文件头，重新定位读取。
                zf.fp.seek(info.header_offset)
                local = zf.fp.read(30)
                if local[:4] != b"PK\x03\x04":
                    print(f"  FAIL: {name}: bad local file header")
                    failures += 1
                    continue
                fname_len, extra_len = struct.unpack_from("<HH", local, 26)
                data_offset = info.header_offset + 30 + fname_len + extra_len
                if info.compress_type != zipfile.ZIP_STORED or data_offset % PAGE_16K != 0:
                    print(
                        f"  FAIL: {name}: zip offset {data_offset} mod 16384={data_offset % PAGE_16K}, "
                        f"compress_type={info.compress_type}"
                    )
                    failures += 1
                else:
                    print(
                        f"  PASS: {name}: {elf_class} LOAD align >= 16384, "
                        f"zip data offset={data_offset} (16 KB aligned, stored)"
                    )
    if checked == 0:
        print("  FAIL: no native .so found in APK")
        return 1
    if failures:
        print(f"RESULT: FAIL ({failures} failing native entries / {checked} checked)")
        return 1
    print(f"RESULT: PASS ({checked} native entries, all 16 KB aligned)")
    return 0


def main(argv: list[str]) -> int:
    if len(argv) < 2:
        print(__doc__)
        return 2
    worst = 0
    for arg in argv[1:]:
        worst = max(worst, check_apk(Path(arg)))
    return worst


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
