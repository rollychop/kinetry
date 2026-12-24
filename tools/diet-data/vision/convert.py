"""Converts the TinyCLIP image tower to TFLite and embeds the dish prompts (CI only; docs/diet-plan.md §9.2).

Runs in the "convert" virtualenv (requirements-convert.txt: CPU torch, litert-torch, litert-quantizer). Writes into
--out:
    model-float.tflite             image tower, float32, input [1,224,224,3] RGB 0..1, output [1,D] L2-normalised
    model-<variant>.tflite         int8 variants (INT8_VARIANTS): dynamic-range or weight-only int8 weights
    synthetic.npy                  the gate's images, uint8 [K,224,224,3] (also used by the per-layer search)
    reference.npy                  PyTorch embeddings of those images, float32 [K,D]
    heldout.npy, reference-heldout.npy   a second set from another seed, never seen by the search: the gate's
                                   held-out check, so a mixed model can't pass by being tuned on its own test images
    text-dishes.npy, text-nonfood.npy, ids.json   the index's vectors (float32) and food ids
    convert.json                   versions and shapes, for the report
check.py (mediapipe virtualenv) adds the metadata, runs the parity gate through ImageEmbedder and writes the
files that are published.
"""
import argparse
import hashlib
import json
import os
import sys

import numpy as np
import torch
import torch.nn.functional as F

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import dishes  # noqa: E402

# CLIP's normalisation (OpenAI mean/std; TinyCLIP keeps it), baked into the model so metadata only scales 0..255.
CLIP_MEAN = (0.48145466, 0.4578275, 0.40821073)
CLIP_STD = (0.26862954, 0.26130258, 0.27577711)
SIZE = 224
# The held-out set's seed: different from synthetic_images' default, and never passed to mixed_search.
HELD_OUT_SEED = 1_000_003


class Tower(torch.nn.Module):
    """NHWC 0..1 in, L2-normalised embedding out: the model is right even where metadata is ignored."""

    def __init__(self, encoder):
        super().__init__()
        self.encoder = encoder
        self.register_buffer("mean", torch.tensor(CLIP_MEAN).view(1, 3, 1, 1))
        self.register_buffer("std", torch.tensor(CLIP_STD).view(1, 3, 1, 1))

    def forward(self, x):
        x = x.permute(0, 3, 1, 2)
        x = (x - self.mean) / self.std
        return F.normalize(self.encoder(x), dim=-1)


def synthetic_images(k, seed=20261224):
    """K deterministic test pictures: gradients, blocks, stripes, discs and noise, so every channel and spatial
    frequency is exercised (no photos are committed or shipped)."""
    rng = np.random.default_rng(seed)
    yy, xx = np.mgrid[0:SIZE, 0:SIZE].astype(np.float32) / (SIZE - 1)
    out = []
    for i in range(k):
        kind = i % 4
        if kind == 0:
            c0, c1 = rng.uniform(0, 1, 3), rng.uniform(0, 1, 3)
            t = (xx * rng.uniform(0.2, 1) + yy * rng.uniform(0.2, 1))[..., None] / 2
            img = c0 * (1 - t) + c1 * t
        elif kind == 1:
            n = int(rng.integers(2, 12))
            cells = rng.uniform(0, 1, (n, n, 3))
            img = cells[(yy * n).astype(int).clip(0, n - 1), (xx * n).astype(int).clip(0, n - 1)]
        elif kind == 2:
            f = rng.uniform(2, 30)
            ph = rng.uniform(0, 6.3, 3)
            img = 0.5 + 0.5 * np.sin(2 * np.pi * f * (xx[..., None] * np.cos(ph) + yy[..., None] * np.sin(ph)) + ph)
        else:
            img = np.full((SIZE, SIZE, 3), rng.uniform(0.2, 0.9, 3))
            for _ in range(int(rng.integers(1, 5))):
                cx, cy, r = rng.uniform(0.2, 0.8), rng.uniform(0.2, 0.8), rng.uniform(0.05, 0.3)
                m = ((xx - cx) ** 2 + (yy - cy) ** 2) < r * r
                img[m] = rng.uniform(0, 1, 3)
            img = img + rng.normal(0, 0.04, img.shape)
        out.append((np.clip(img, 0, 1) * 255).round().astype(np.uint8))
    return np.stack(out)


def load_model(cream_src, ckpt, name):
    sys.path.insert(0, cream_src)
    import open_clip  # TinyCLIP's fork, from the pinned commit

    model = open_clip.create_model(name, pretrained=ckpt)
    model.eval()
    return model, open_clip.get_tokenizer(name)


def text_vectors(model, tokenizer, prompts_per_item):
    out = []
    with torch.no_grad():
        for ps in prompts_per_item:
            t = model.encode_text(tokenizer(ps))
            t = F.normalize(t.float(), dim=-1).mean(dim=0)
            out.append(F.normalize(t, dim=-1).numpy())
    return np.stack(out).astype(np.float32)


# int8 variants, in the order check.py prefers them (first one that passes the gate ships). "cf" quantizes only the
# convolution and fully connected weights (channelwise) and leaves the attention pool's other constants in float.
INT8_VARIANTS = {
    "dyn-int8-cf": ("dynamic", ("CONV_2D", "FULLY_CONNECTED")),
    "wo-int8-cf": ("weight_only", ("CONV_2D", "FULLY_CONNECTED")),
    "dyn-int8": ("dynamic", ("ALL_SUPPORTED",)),
    "wo-int8": ("weight_only", ("ALL_SUPPORTED",)),
}


def _lq():
    try:
        import litert_quantizer as lq
        from litert_quantizer import algorithm_manager, qtyping, quantizer, recipe_manager
    except ImportError:  # the package's former name
        import ai_edge_quantizer as lq  # noqa: F401
        from ai_edge_quantizer import algorithm_manager, qtyping, quantizer, recipe_manager
    return algorithm_manager, qtyping, quantizer, recipe_manager


def _recipe(kind, ops, scopes=None):
    """[scopes]: {op scope: "int8" | "fp16"} for a per-layer (mixed) recipe; otherwise every op of [ops]."""
    am, qt, _, recipe_manager = _lq()
    rm = recipe_manager.RecipeManager()
    ch = qt.QuantGranularity.CHANNELWISE
    if scopes is not None:
        import re
        for scope, (op, how) in scopes.items():
            name = getattr(qt.TFLOperationName, op)
            if how == "fp16":
                rm.add_weight_only_config(regex=re.escape(scope), operation_name=name, num_bits=16,
                                          algorithm_key=am.AlgorithmName.FLOAT_CASTING)
            else:
                rm.add_weight_only_config(regex=re.escape(scope), operation_name=name, num_bits=8, granularity=ch)
        return rm.get_quantization_recipe()
    for op in ops:
        name = getattr(qt.TFLOperationName, op)
        if kind == "dynamic":
            rm.add_dynamic_config(regex=".*", operation_name=name, num_bits=8, granularity=ch)
        elif kind == "weight_only_mse":
            rm.add_weight_only_config(regex=".*", operation_name=name, num_bits=8, granularity=ch, algorithm_key=am.AlgorithmName.MSE)
        else:
            rm.add_weight_only_config(regex=".*", operation_name=name, num_bits=8, granularity=ch)
    return rm.get_quantization_recipe()


def quantize(src, dst, kind, ops, scopes=None):
    _, _, quantizer, _ = _lq()
    qt = quantizer.Quantizer(src)
    qt.load_quantization_recipe(_recipe(kind, ops, scopes))
    if os.path.exists(dst):
        os.remove(dst)
    qt.quantize().export_model(dst)
    inline_buffers(dst)


def inline_buffers(path):
    """The quantizer stores weights over 256 KB after the flatbuffer (offset buffers). Older readers, such as the
    metadata writer, drop them, so write the model again with every buffer inside the flatbuffer (a few MB, far
    from the 2 GB flatbuffer limit)."""
    from ai_edge_litert.tools import flatbuffer_utils as fbu

    with open(path, "rb") as f:
        model = fbu.read_model_from_bytearray(bytearray(f.read()))
    with open(path, "wb") as f:
        f.write(fbu.convert_object_to_bytearray(model))


def litert_embed(path, imgs):
    """Embeddings from LiteRT's own interpreter (the same kernels MediaPipe wraps), for the per-layer search."""
    from ai_edge_litert.interpreter import Interpreter

    it = Interpreter(model_path=path)
    it.allocate_tensors()
    i, o = it.get_input_details()[0]["index"], it.get_output_details()[0]["index"]
    out = []
    for im in imgs:
        it.set_tensor(i, (im[None].astype(np.float32) / 255.0))
        it.invoke()
        out.append(np.array(it.get_tensor(o)).reshape(-1))
    out = np.stack(out)
    return out / np.linalg.norm(out, axis=1, keepdims=True)


def mixed_search(float_path, out_dir, imgs, ref, target=0.985):
    """Per-layer sensitivity: quantize one conv/FC weight at a time (int8, channelwise, min-max) and measure the
    embedding's drop; then keep the most sensitive layers in fp16 and the rest in int8, adding layers to the fp16
    set until every gate image reaches [target]. Writes model-mixed.tflite and returns its report."""
    from litert_quantizer.utils import tfl_flatbuffer_utils as tu

    model = tu.read_model(float_path)
    sg = model.subgraphs[0]
    layers = []
    for idx, op in enumerate(sg.operators):
        try:
            name = tu.get_op_name_by_index(model, 0, idx)
        except KeyError:  # an op the quantizer has no name for (never a conv or FC)
            continue
        if name not in ("CONV_2D", "FULLY_CONNECTED", "DEPTHWISE_CONV_2D") or len(op.inputs) < 2:
            continue
        w = sg.tensors[op.inputs[1]]
        if w.buffer <= 0:  # an activation, not a constant weight
            continue
        layers.append((tu.get_op_scope(op, sg.tensors), name, int(np.prod(w.shape))))
    few = imgs[:8]
    tmp = os.path.join(out_dir, "probe.tflite")
    drops = []
    for scope, name, n in layers:
        quantize(float_path, tmp, None, None, scopes={scope: (name, "int8")})
        c = float((litert_embed(tmp, few) * ref[:8]).sum(axis=1).min())
        drops.append((1 - c, scope, name, n))
    drops.sort(reverse=True)
    print("most sensitive layers (drop, op, weights):")
    for d, scope, name, n in drops[:12]:
        print(f"  {d:.4f} {name} {n:,} {scope[:90]}")
    best = None
    for k in (0, 1, 2, 3, 4, 6, 8, 12, 16, 24, 32, len(drops)):
        k = min(k, len(drops))
        plan = {scope: (name, "fp16" if i < k else "int8") for i, (_, scope, name, _) in enumerate(drops)}
        dst = os.path.join(out_dir, "model-mixed.tflite")
        quantize(float_path, dst, None, None, scopes=plan)
        c = (litert_embed(dst, imgs) * ref).sum(axis=1)
        fp16_weights = sum(n for i, (_, _, _, n) in enumerate(drops) if i < k)
        best = {"fp16Layers": k, "layers": len(drops), "fp16Weights": fp16_weights, "minCos": float(c.min()),
                "meanCos": float(c.mean()), "bytes": os.path.getsize(dst),
                "top": [{"drop": round(d, 5), "op": name, "weights": n} for d, _, name, n in drops[:12]]}
        print(f"fp16 layers {k}: min {c.min():.4f} mean {c.mean():.4f} bytes {best['bytes']:,}")
        if c.min() >= target:
            break
    if os.path.exists(tmp):
        os.remove(tmp)
    return best


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--ckpt", required=True)
    ap.add_argument("--cream-src", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--skip-quant", action="store_true",
                    help="float model and text vectors only (a release that reuses the pinned model: model.lock reuseModel)")
    args = ap.parse_args()
    with open(os.path.join(HERE, "model.lock.json")) as f:
        lock = json.load(f)
    os.makedirs(args.out, exist_ok=True)
    torch.manual_seed(0)

    model, tokenizer = load_model(args.cream_src, args.ckpt, lock["model"]["name"])
    tower = Tower(model._image_encoder).eval()

    imgs = synthetic_images(lock["gates"]["syntheticImages"])
    np.save(os.path.join(args.out, "synthetic.npy"), imgs)
    with torch.no_grad():
        ref = tower(torch.from_numpy(imgs.astype(np.float32) / 255.0)).numpy().astype(np.float32)
        # The wrapper must agree with the fork's own path (encode_image after CLIP preprocessing).
        x = (torch.from_numpy(imgs.astype(np.float32) / 255.0).permute(0, 3, 1, 2) - tower.mean) / tower.std
        own = F.normalize(model.encode_image(x).float(), dim=-1).numpy()
    agree = float((ref * own).sum(axis=1).min())
    print(f"wrapper vs encode_image: min cosine {agree:.6f}")
    if agree < 0.9999:
        sys.exit("The wrapper does not match TinyCLIP's encode_image")
    np.save(os.path.join(args.out, "reference.npy"), ref)
    held = synthetic_images(lock["gates"].get("heldOutImages", 32), seed=HELD_OUT_SEED)
    with torch.no_grad():
        held_ref = tower(torch.from_numpy(held.astype(np.float32) / 255.0)).numpy().astype(np.float32)
    np.save(os.path.join(args.out, "heldout.npy"), held)
    np.save(os.path.join(args.out, "reference-heldout.npy"), held_ref)

    import litert_torch

    sample = (torch.from_numpy(imgs[:1].astype(np.float32) / 255.0),)
    edge = litert_torch.convert(tower, sample)
    float_path = os.path.join(args.out, "model-float.tflite")
    edge.export(float_path)
    got = np.asarray(edge(*sample)).reshape(1, -1)
    print(f"litert-torch float vs torch: cosine {float((got[0] * ref[0]).sum()):.6f}")

    variants = {}
    for name, (kind, ops) in ({} if args.skip_quant else INT8_VARIANTS).items():
        dst = os.path.join(args.out, f"model-{name}.tflite")
        try:
            quantize(float_path, dst, kind, ops)
            variants[name] = os.path.getsize(dst)
        except Exception as e:  # reported; check.py fails the run if no int8 model passes
            print(f"quantize {name} failed: {type(e).__name__}: {e}")
    mixed = None
    try:
        if not args.skip_quant:
            mixed = mixed_search(float_path, args.out, imgs, ref)
            variants["mixed"] = mixed["bytes"]
    except Exception as e:
        import traceback
        traceback.print_exc()
        print(f"mixed search failed: {type(e).__name__}: {e}")

    items = dishes.dish_prompts()
    ids = [i for i, _ in items]
    dish_vec = text_vectors(model, tokenizer, [p for _, p in items])
    non_food = text_vectors(model, tokenizer, [[p] for p in dishes.non_food_prompts()])
    np.save(os.path.join(args.out, "text-dishes.npy"), dish_vec)
    np.save(os.path.join(args.out, "text-nonfood.npy"), non_food)
    with open(os.path.join(args.out, "ids.json"), "w") as f:
        json.dump(ids, f)

    # A text sanity check: each dish's own first prompt is nearest to its own vector for most dishes.
    with torch.no_grad():
        firsts = F.normalize(model.encode_text(tokenizer([p[0] for _, p in items])).float(), dim=-1).numpy()
    top1 = float((np.argmax(firsts @ dish_vec.T, axis=1) == np.arange(len(ids))).mean())
    print(f"text self-check: {top1:.3f} of dishes nearest to their own prompt")

    import importlib.metadata as md

    # The temperature the app's softmax assumes (VisionScoring.TEMPERATURE = 0.02) is 1 / TinyCLIP's logit scale of
    # 50; record the model's own so check.py can compare the two (it fails when scale x T is off by more than 5 %).
    logit_scale = float(model.logit_scale.exp()) if hasattr(model, "logit_scale") else None
    print(f"logit scale: {logit_scale}")

    info = {
        "dim": int(ref.shape[1]),
        "logitScale": logit_scale,
        "heldOutSeed": HELD_OUT_SEED,
        "skipQuant": args.skip_quant,
        "dishes": len(ids),
        "nonFood": int(non_food.shape[0]),
        "floatBytes": os.path.getsize(float_path),
        "int8Bytes": variants,
        "mixed": mixed,
        "textSelfTop1": top1,
        "checkpointSha256": hashlib.sha256(open(args.ckpt, "rb").read()).hexdigest(),
        "versions": {p: md.version(p) for p in ("torch", "litert-torch", "numpy") if _has(md, p)},
    }
    with open(os.path.join(args.out, "convert.json"), "w") as f:
        json.dump(info, f, indent=1)
    print(json.dumps(info, indent=1))


def _has(md, p):
    try:
        md.version(p)
        return True
    except md.PackageNotFoundError:
        return False


if __name__ == "__main__":
    main()
