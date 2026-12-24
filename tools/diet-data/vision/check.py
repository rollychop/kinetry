"""Adds MediaPipe metadata, runs the parity gate through ImageEmbedder and writes the files to publish (CI only).

Two phases, two virtualenvs:
- `--phase meta` (requirements-meta.txt: mediapipe 0.10.21) writes the TFLite metadata. MediaPipe's 1.x Python
  wheels ship the metadata writer without its compiled version helper (`mediapipe.tasks.cc` is missing), so the
  last wheel that has it writes the metadata; the metadata schema is the same.
- `--phase gate` (requirements-check.txt: mediapipe 1.4.0, the version the app ships) runs the gate and writes
  the files. The gate loads each model with mediapipe.tasks.python.vision.ImageEmbedder, the same C++ graph as on Android,
not a bare TFLite interpreter. Fails the run when ImageEmbedder refuses the model (then the app would need the
LiteRT runtime: the owner's call, docs/diet-plan.md §9.2), when float parity < gates.cosineFloat, when no int8
model reaches gates.cosineInt8 on BOTH image sets (the search's own set and the held-out set convert.py makes
from another seed, which the per-layer search never sees), or when the chosen model is over gates.maxModelBytes.
"pinned" is the model the app pins now (assets/diet/vision-manifest.json), downloaded by the workflow into
work/meta-pinned.tflite: it is always measured on both sets (so a published model's held-out parity is on record
without a rebuild), and with model.lock "reuseModel": true it is the only candidate, so a release that changes
only the dish index keeps the installed model (publish_vision.py copies its manifest entry unchanged).
Writes into --dist:
    food-vision-v<M>.tflite.gz          the chosen model (gzip, no timestamp)
    food-vision-index-v<M>.bin.gz       dish and non-food text vectors, tied to the model's SHA-256
    check.json, report.md               cosines, sizes, which int8 variant shipped
"""
import argparse
import gzip
import hashlib
import json
import os
import shutil
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import index_file  # noqa: E402


def with_metadata(model_path, out_path):
    from mediapipe.tasks.python.metadata.metadata_writers import metadata_writer

    with open(model_path, "rb") as f:
        buf = bytearray(f.read())
    writer = metadata_writer.MetadataWriter.create(buf)
    model, _ = (
        writer.add_general_info(
            "Kinetry food photo embedder",
            "TinyCLIP ResNet-19M image tower (MIT, Microsoft; trained on LAION-400M). Input RGB 224x224; "
            "CLIP normalisation is inside the model, so the metadata only maps 0..255 to 0..1.",
        )
        .add_image_input(norm_mean=[0.0, 0.0, 0.0], norm_std=[255.0, 255.0, 255.0])
        .add_feature_output(name="embedding", description="L2-normalised image embedding")
        .populate()
    )
    with open(out_path, "wb") as f:
        f.write(model)


def embed_all(model_path, imgs):
    import mediapipe as mp
    from mediapipe.tasks.python import BaseOptions
    from mediapipe.tasks.python.vision import ImageEmbedder, ImageEmbedderOptions

    opts = ImageEmbedderOptions(base_options=BaseOptions(model_asset_path=model_path), l2_normalize=True, quantize=False)
    out = []
    with ImageEmbedder.create_from_options(opts) as emb:
        for im in imgs:
            r = emb.embed(mp.Image(image_format=mp.ImageFormat.SRGB, data=np.ascontiguousarray(im)))
            out.append(np.asarray(r.embeddings[0].embedding, dtype=np.float32))
    return np.stack(out)


def cosines(a, b):
    a = a / np.linalg.norm(a, axis=1, keepdims=True)
    b = b / np.linalg.norm(b, axis=1, keepdims=True)
    return (a * b).sum(axis=1)


def gz(src, dst):
    with open(src, "rb") as f, open(dst, "wb") as raw:
        with gzip.GzipFile(filename="", mode="wb", fileobj=raw, mtime=0, compresslevel=9) as z:
            shutil.copyfileobj(f, z)


def sha(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


# The float model, then the int8 variants in the order of preference (convert.py INT8_VARIANTS).
VARIANTS = ("float", "dyn-int8-cf", "wo-int8-cf", "dyn-int8", "wo-int8", "mixed")
PINNED = "pinned"


def app_temperature(root):
    """VisionScoring.TEMPERATURE from the app's Kotlin source: the softmax temperature the phone uses."""
    import re
    src = open(os.path.join(root, "core", "src", "main", "kotlin", "app", "klabs", "kinetry", "core", "diet",
                            "VisionScoring.kt"), encoding="utf-8").read()
    return float(re.search(r"const val TEMPERATURE = ([0-9.]+)", src).group(1))


def scale_matches(logit_scale, temperature, tolerance=0.05):
    """The app's softmax is CLIP's only when 1 / T is the model's logit scale (within 5 %)."""
    return logit_scale is not None and abs(logit_scale * temperature - 1.0) <= tolerance


def passes(r, g, held_out):
    """A candidate ships only when it reaches the int8 gate on the search's set and, when there is one, the held-out set."""
    if "error" in r or r["bytes"] > g["maxModelBytes"] or r["minCos"] < g["cosineInt8"]:
        return False
    return not held_out or r.get("heldOutMinCos", -1.0) >= g["cosineInt8"]


def phase_meta(work):
    """Writes meta-<variant>.tflite for each converted model; a failure is recorded for the gate to report."""
    errors = {}
    for name in VARIANTS:
        src = os.path.join(work, f"model-{name}.tflite")
        if not os.path.exists(src):
            continue
        try:
            with_metadata(src, os.path.join(work, f"meta-{name}.tflite"))
        except Exception as e:
            errors[name] = f"metadata: {type(e).__name__}: {e}"
        print(name, errors.get(name, "metadata written"))
    with open(os.path.join(work, "meta-errors.json"), "w") as f:
        json.dump(errors, f)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--phase", choices=("meta", "gate"), required=True)
    ap.add_argument("--work", required=True, help="convert.py's --out")
    ap.add_argument("--dist")
    args = ap.parse_args()
    if args.phase == "meta":
        phase_meta(args.work)
        return
    with open(os.path.join(HERE, "model.lock.json")) as f:
        lock = json.load(f)
    g, v = lock["gates"], lock["visionVersion"]
    os.makedirs(args.dist, exist_ok=True)
    imgs = np.load(os.path.join(args.work, "synthetic.npy"))
    ref = np.load(os.path.join(args.work, "reference.npy"))
    held_path = os.path.join(args.work, "heldout.npy")
    held = np.load(held_path) if os.path.exists(held_path) else None
    held_ref = np.load(os.path.join(args.work, "reference-heldout.npy")) if held is not None else None
    reuse = bool(lock.get("reuseModel"))
    meta_errors = {}
    if os.path.exists(os.path.join(args.work, "meta-errors.json")):
        meta_errors = json.load(open(os.path.join(args.work, "meta-errors.json")))

    results, failures = {}, []
    for name in VARIANTS + (PINNED,):
        dst = os.path.join(args.work, f"meta-{name}.tflite")
        if name in meta_errors or not os.path.exists(dst):
            if name != PINNED or reuse:
                results[name] = {"error": meta_errors.get(name, "not built")}
            continue
        try:
            c = cosines(embed_all(dst, imgs), ref)
            results[name] = {"bytes": os.path.getsize(dst), "minCos": float(c.min()), "meanCos": float(c.mean())}
            if held is not None:
                h = cosines(embed_all(dst, held), held_ref)
                results[name].update(heldOutMinCos=float(h.min()), heldOutMeanCos=float(h.mean()))
        except Exception as e:
            results[name] = {"error": f"{type(e).__name__}: {e}"}
        print(name, results[name])

    fl = results["float"]
    if "error" in fl and fl["error"].startswith("metadata:"):
        failures.append(f"Metadata could not be written: {fl['error']}")
    elif "error" in fl and fl["error"].startswith("OSError"):
        failures.append(f"MediaPipe could not start on the runner: {fl['error']}")
    elif "error" in fl:
        failures.append(f"ImageEmbedder refused the float model: {fl['error']}. Stop and ask the owner (LiteRT runtime).")
    elif fl["minCos"] < g["cosineFloat"]:
        failures.append(f"float parity {fl['minCos']:.4f} < {g['cosineFloat']}")
    chosen = None
    for name in ((PINNED,) if reuse else VARIANTS[1:]):
        if passes(results.get(name, {"error": "not built"}), g, held is not None):
            chosen = name
            break
    if chosen is None:
        sets = "both image sets" if held is not None else "the gate images"
        what = "the pinned model (reuseModel)" if reuse else "no int8 model"
        failures.append(f"{what} did not reach cosine {g['cosineInt8']} on {sets} within {g['maxModelBytes']} bytes")

    app_t = app_temperature(os.path.dirname(os.path.dirname(os.path.dirname(HERE))))
    scale = json.load(open(os.path.join(args.work, "convert.json"))).get("logitScale")
    if not scale_matches(scale, app_t):
        failures.append(f"logit scale {scale} doesn't match the app's VisionScoring.TEMPERATURE {app_t} (1 / T must be the scale)")
    report = {"visionVersion": v, "results": results, "chosen": chosen, "failures": failures,
              "convert": json.load(open(os.path.join(args.work, "convert.json")))}
    if chosen:
        model = os.path.join(args.work, f"meta-{chosen}.tflite")
        model_sha = sha(model)
        index_path = os.path.join(args.work, f"food-vision-index-v{v}.bin")
        dish = np.load(os.path.join(args.work, "text-dishes.npy"))
        non_food = np.load(os.path.join(args.work, "text-nonfood.npy"))
        ids = json.load(open(os.path.join(args.work, "ids.json")))
        index_file.write(index_path, model_sha, ids, dish.tolist(), non_food.tolist())
        back = index_file.read(index_path)
        if back["ids"] != ids or back["modelSha256"] != model_sha:
            failures.append("index did not read back")
        model_out = os.path.join(args.work, f"food-vision-v{v}.tflite")
        shutil.copyfile(model, model_out)
        if chosen != PINNED:  # a reused model stays in its own release; nothing new to upload
            gz(model_out, os.path.join(args.dist, f"food-vision-v{v}.tflite.gz"))
        gz(index_path, os.path.join(args.dist, f"food-vision-index-v{v}.bin.gz"))
        report["files"] = {
            "model": {"unpackedSize": os.path.getsize(model_out), "unpackedSha256": model_sha, "reused": chosen == PINNED},
            "index": {"unpackedSize": os.path.getsize(index_path), "unpackedSha256": sha(index_path)},
        }

    with open(os.path.join(args.dist, "check.json"), "w") as f:
        json.dump(report, f, indent=1)
    lines = [f"# Food photo model vision-v{v}", "",
             f"Model: {lock['model']['name']} ({lock['model']['pretrain']}), {lock['model']['licence']}.",
             "Parity through MediaPipe ImageEmbedder on synthetic images (min / mean cosine vs PyTorch), on the set the",
             "per-layer search used and on a held-out set from another seed it never saw:", ""]
    for k, r in results.items():
        if "error" in r:
            lines.append(f"- {k}: {r['error']}")
            continue
        held_txt = f"; held-out {r['heldOutMinCos']:.4f} / {r['heldOutMeanCos']:.4f}" if "heldOutMinCos" in r else ""
        lines.append(f"- {k}: {r['minCos']:.4f} / {r['meanCos']:.4f}{held_txt}, {r['bytes']:,} bytes")
    conv = report["convert"]
    if conv.get("logitScale"):
        lines += ["", f"TinyCLIP logit scale {conv['logitScale']:.2f} (the app's softmax uses T = {app_t}, scale {1 / app_t:.0f})."]
    lines += ["", f"Shipped: {chosen or 'nothing'}.", "Accuracy on food photos: not yet measured (Beta)."]
    if failures:
        lines += ["", "Failures:"] + [f"- {x}" for x in failures]
    with open(os.path.join(args.dist, "report.md"), "w") as f:
        f.write("\n".join(lines) + "\n")
    print("\n".join(lines))
    if failures:
        sys.exit(1)


if __name__ == "__main__":
    main()
