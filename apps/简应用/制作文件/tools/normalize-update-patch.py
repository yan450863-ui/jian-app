"""Normalize jbsdiff 1.0 output to a BSDIFF40 patch without unused padding."""

import argparse
import bz2
from pathlib import Path


def offset(data):
    if len(data) != 8:
        raise ValueError("Incomplete BSDIFF40 integer")
    number = int.from_bytes(data, "little")
    magnitude = number & ((1 << 63) - 1)
    return -magnitude if number >> 63 else magnitude


def normalize(data):
    if data[:8] != b"BSDIFF40" or len(data) < 32:
        raise ValueError("Expected a BSDIFF40 patch")
    control_size, diff_size, target_size = (offset(data[i:i + 8]) for i in (8, 16, 24))
    diff_begin = 32 + control_size
    extra_begin = diff_begin + diff_size
    if not (0 < control_size and 0 < diff_size and extra_begin < len(data) and 0 < target_size <= 48 << 20):
        raise ValueError("Invalid patch dimensions")
    control = bz2.decompress(data[32:diff_begin])
    if len(control) % 24:
        raise ValueError("Incomplete control block")
    diff_used = extra_used = 0
    for pos in range(0, len(control), 24):
        add, copy = offset(control[pos:pos + 8]), offset(control[pos + 8:pos + 16])
        if min(add, copy) < 0 or diff_used + extra_used >= target_size:
            raise ValueError("Invalid control block")
        diff_used += add
        extra_used += copy
    if diff_used + extra_used != target_size:
        raise ValueError("Incomplete target")

    def trim_padding(compressed, used):
        raw = bz2.decompress(compressed)
        if len(raw) < used or any(memoryview(raw)[used:]):
            raise ValueError("Unexpected trailing data")
        return bz2.compress(raw[:used])

    diff = trim_padding(data[diff_begin:extra_begin], diff_used)
    extra = trim_padding(data[extra_begin:], extra_used)
    return data[:16] + len(diff).to_bytes(8, "little") + data[24:diff_begin] + diff + extra


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    normalized = normalize(args.source.read_bytes())
    with args.output.open("xb") as output:
        output.write(normalized)
