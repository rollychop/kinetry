"""The food photo index file (standard library only; the app's reader is core/diet/VisionIndex.kt).

Little-endian layout, version 1:
    "KVIX"                       4 bytes magic
    u16 format version (1)
    u16 dimension D
    u32 dish count N
    u32 non-food count M
    32 bytes                     SHA-256 of the model file this index was built with (the .tflite, unpacked)
    N x (u16 length, UTF-8 id)   food ids in the base pack ("kin:<recipe id>")
    (N + M) x D float16          L2-normalised text embeddings: the N dishes, then the M non-food prompts
"""
import struct

MAGIC = b"KVIX"
VERSION = 1


def write(path, model_sha256_hex, ids, dish_vectors, non_food_vectors):
    dim = len(dish_vectors[0]) if dish_vectors else 0
    if len(ids) != len(dish_vectors):
        raise ValueError("one vector per id")
    if dim == 0 or dim > 0xFFFF:
        raise ValueError("bad dimension")
    for v in list(dish_vectors) + list(non_food_vectors):
        if len(v) != dim:
            raise ValueError("vectors differ in length")
    sha = bytes.fromhex(model_sha256_hex)
    if len(sha) != 32:
        raise ValueError("model hash must be SHA-256")
    with open(path, "wb") as f:
        f.write(MAGIC)
        f.write(struct.pack("<HHII", VERSION, dim, len(ids), len(non_food_vectors)))
        f.write(sha)
        for i in ids:
            b = i.encode("utf-8")
            if len(b) > 0xFFFF:
                raise ValueError("id too long")
            f.write(struct.pack("<H", len(b)))
            f.write(b)
        for v in list(dish_vectors) + list(non_food_vectors):
            f.write(struct.pack(f"<{dim}e", *[float(x) for x in v]))


def read(path):
    with open(path, "rb") as f:
        data = f.read()
    if data[:4] != MAGIC:
        raise ValueError("not an index file")
    version, dim, n, m = struct.unpack_from("<HHII", data, 4)
    if version != VERSION:
        raise ValueError(f"index version {version}")
    off = 16
    sha = data[off:off + 32].hex()
    off += 32
    ids = []
    for _ in range(n):
        (ln,) = struct.unpack_from("<H", data, off)
        off += 2
        ids.append(data[off:off + ln].decode("utf-8"))
        off += ln
    vecs = []
    for _ in range(n + m):
        vecs.append(list(struct.unpack_from(f"<{dim}e", data, off)))
        off += 2 * dim
    if off != len(data):
        raise ValueError("trailing bytes")
    return {"modelSha256": sha, "dim": dim, "ids": ids, "dishes": vecs[:n], "nonFood": vecs[n:]}
