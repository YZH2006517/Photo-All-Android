"""Packs the app's LUTs (android/app/src/main/assets/luts/**/*.rgb) small, losslessly.

A .rgb is an N^3 cube of 8-bit RGB, red fastest (33^3: 107 811 bytes). Its .rgbz holds the
same bytes, read back exactly (LutLibrary.unpack):

    "LZ" 1 N   then raw deflate of the cube's differences:
               each byte minus the one a texel before along red (the first of a row: itself),
               then each of those minus the one a row before along green (the first row: itself),
               mod 256.

A LUT changes slowly across the cube, so the differences are mostly near 0 and deflate well:
all 416 together go from 32.7 MB (zipped as they were) to about 10.6 MB.

    python tools/pack_luts.py          # packs every .rgb (and removes it once read back exact)

Run it after any convert_*.py script (they write .rgb; the app still reads a .rgb if no .rgbz).
"""
import pathlib
import sys
import zlib

import numpy as np

ROOT = pathlib.Path(__file__).resolve().parent.parent / 'android' / 'app' / 'src' / 'main' / 'assets' / 'luts'


def pack(raw: bytes) -> bytes:
    n = round((len(raw) / 3) ** (1 / 3))
    assert n ** 3 * 3 == len(raw) and n < 256, 'not a cube'
    a = np.frombuffer(raw, np.uint8).reshape(n, n, n, 3).astype(np.int16)  # [b][g][r][c]
    d = a.copy()
    d[:, :, 1:] -= a[:, :, :-1]
    e = d.copy()
    e[:, 1:] -= d[:, :-1]
    z = zlib.compressobj(9, zlib.DEFLATED, -15)
    body = z.compress((e & 255).astype(np.uint8).tobytes()) + z.flush()
    return b'LZ' + bytes([1, n]) + body


def unpack(data: bytes) -> bytes:
    assert data[:3] == b'LZ\x01'
    n = data[3]
    e = np.frombuffer(zlib.decompress(data[4:], -15), np.uint8).reshape(n, n, n, 3)
    d = np.cumsum(e.astype(np.uint32), axis=1) & 255
    a = np.cumsum(d, axis=2) & 255
    return a.astype(np.uint8).tobytes()


def main():
    files = sorted(ROOT.rglob('*.rgb'))
    before = after = 0
    for f in files:
        raw = f.read_bytes()
        packed = pack(raw)
        assert unpack(packed) == raw, f
        f.with_suffix('.rgbz').write_bytes(packed)
        f.unlink()
        before += len(zlib.compress(raw, 9)); after += len(packed)
    print(f'{len(files)} LUTs: {before / 1e6:.1f} MB zipped as they were -> {after / 1e6:.1f} MB')


if __name__ == '__main__':
    sys.exit(main())
