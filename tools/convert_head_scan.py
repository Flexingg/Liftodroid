#!/usr/bin/env python3
"""
Turns the Lee Perry-Smith head scan (glTF binary) into the compact mesh the app draws for AirPods.

Source: three.js, examples/models/gltf/LeePerrySmith/LeePerrySmith.glb
  "Infinite, 3D Head Scan by Lee Perry-Smith is licensed under a Creative Commons Attribution 3.0 Unported License.
   Based on a work at www.triplegangers.com." (Infinite-Realities, http://www.ir-ltd.net/)

What it does:
  * moves the origin to the top of the neck, between and a little below the ears, where the head turns about;
  * scales the head (crown to chin) to about two of the app's model units;
  * gives every vertex a weight: 0 on the shoulders (they stay square to the viewer), 1 on the head (it turns
    with the AirPods), blending up the neck so a turn twists the neck instead of breaking it.

Output, little-endian: b"LDM1", int32 vertex count, int32 triangle count, float32[n*3] positions,
float32[n*3] normals, float32[n] weights, uint16[t*3] indices.

Usage: python3 tools/convert_head_scan.py LeePerrySmith.glb app/src/main/assets/models/head.bin
"""
import json
import struct
import sys

import numpy as np

# In the scan's own units: where the head turns about, and how big it is drawn.
PIVOT = np.array([-0.09, 1.0, -0.2], dtype=np.float32)
SCALE = 0.46
# The neck blend, as heights in the scan's units: all shoulder below NECK_LOW, all head above NECK_HIGH.
NECK_LOW = -1.5
NECK_HIGH = -0.3


def read_glb(path):
    b = open(path, "rb").read()
    jlen = struct.unpack("<I", b[12:16])[0]
    gltf = json.loads(b[20:20 + jlen])
    off = 20 + jlen
    blen = struct.unpack("<I", b[off:off + 4])[0]
    data = b[off + 8:off + 8 + blen]

    def accessor(i):
        a = gltf["accessors"][i]
        v = gltf["bufferViews"][a["bufferView"]]
        dtype = {5126: np.float32, 5123: np.uint16, 5125: np.uint32}[a["componentType"]]
        width = {"SCALAR": 1, "VEC2": 2, "VEC3": 3}[a["type"]]
        start = v.get("byteOffset", 0) + a.get("byteOffset", 0)
        arr = np.frombuffer(data, dtype=dtype, count=a["count"] * width, offset=start)
        return arr.reshape(-1, width) if width > 1 else arr

    prim = gltf["meshes"][0]["primitives"][0]
    return (
        accessor(prim["attributes"]["POSITION"]).astype(np.float32),
        accessor(prim["attributes"]["NORMAL"]).astype(np.float32),
        accessor(prim["indices"]).astype(np.int64).reshape(-1, 3),
    )


def smoothstep(lo, hi, x):
    t = np.clip((x - lo) / (hi - lo), 0.0, 1.0)
    return t * t * (3 - 2 * t)


def main(src, dst):
    pos, nrm, idx = read_glb(src)
    weights = smoothstep(NECK_LOW, NECK_HIGH, pos[:, 1]).astype(np.float32)
    pos = (pos - PIVOT) * SCALE
    nrm = nrm / np.linalg.norm(nrm, axis=1, keepdims=True)
    assert len(pos) < 65536
    with open(dst, "wb") as f:
        f.write(b"LDM1")
        f.write(struct.pack("<ii", len(pos), len(idx)))
        f.write(pos.astype("<f4").tobytes())
        f.write(nrm.astype("<f4").tobytes())
        f.write(weights.astype("<f4").tobytes())
        f.write(idx.astype("<u2").tobytes())
    print(f"{dst}: {len(pos)} vertices, {len(idx)} triangles")
    print("nose tip", pos[np.argmax(pos[:, 2])], "crown", pos[np.argmax(pos[:, 1])], "lowest", pos[:, 1].min())


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
