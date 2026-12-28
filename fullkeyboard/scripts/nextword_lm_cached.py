#!/usr/bin/env python3
"""A trained next-word model (small_lm.py / en_lm.py checkpoint) in the form the keyboard runs (MirzaLmPredictor):
one int8 ONNX graph that reads new pieces after a cache of the pieces read before.
    inputs   ids (B, T) int64, pk and pv (layers, B, heads, P, width) float
    outputs  row (B, pieces): log-probabilities of the piece after the last one; k and v (layers, B, heads, P + T, width)
Also writes the pieces as the keyboard reads them (pieces.tsv) and reference answers for the keyboard's tests
(golden.json: SentencePiece's piece numbers of 300 texts; the search's three words for 300 questions).

    python nextword_lm_cached.py <model.pt> <spm.model> <test text, one run of words a line> <out folder>

Needs torch, onnx, onnxruntime, sentencepiece (on uln: ~/.local/share/small-fa-bench/venv). The plain export of
en_lm.py (ids -> logits) is not this form: the keyboard cannot run it.
"""
import json, math, os, random, sys
import numpy as np
import torch, torch.nn as nn, torch.nn.functional as F

CTX, BEAM, DEPTH, CONTEXT = 64, 4, 4, 59
ZW = "\u200c"


class Block(nn.Module):
    def __init__(s, d, h):
        super().__init__()
        s.h = h; s.ln1 = nn.LayerNorm(d); s.qkv = nn.Linear(d, 3 * d, bias=False); s.proj = nn.Linear(d, d, bias=False)
        s.ln2 = nn.LayerNorm(d); s.fc = nn.Linear(d, 4 * d, bias=False); s.out = nn.Linear(4 * d, d, bias=False)


class GPT(nn.Module):
    """The trained model's weights (the training file's GPT); read here through the cache."""
    def __init__(s, vocab, d, layers, heads):
        super().__init__()
        s.tok = nn.Embedding(vocab, d); s.pos = nn.Embedding(CTX, d)
        s.blocks = nn.ModuleList(Block(d, heads) for _ in range(layers)); s.ln = nn.LayerNorm(d)

    def forward(s, ids, pk, pv):
        B, T = ids.shape
        P = pk.shape[3]
        x = s.tok(ids) + s.pos(torch.arange(P, P + T))
        # New piece i reads the cache and the new pieces up to itself.
        seen = torch.arange(P + T).unsqueeze(0) <= (torch.arange(T).unsqueeze(1) + P)
        ks, vs = [], []
        for l, b in enumerate(s.blocks):
            D = x.shape[-1]
            q, k, v = b.qkv(b.ln1(x)).view(B, T, 3, b.h, D // b.h).permute(2, 0, 3, 1, 4)
            k = torch.cat([pk[l], k], 2); v = torch.cat([pv[l], v], 2)
            a = (q @ k.transpose(-1, -2)) / math.sqrt(D // b.h)
            a = torch.softmax(a.masked_fill(~seen, float("-inf")), -1)
            x = x + b.proj((a @ v).transpose(1, 2).reshape(B, T, D))
            x = x + b.out(F.gelu(b.fc(b.ln2(x))))
            ks.append(k); vs.append(v)
        row = torch.log_softmax(s.ln(x[:, -1]) @ s.tok.weight.T, -1)
        return row, torch.stack(ks), torch.stack(vs)


def export(checkpoint, out):
    from onnxruntime.quantization import quantize_dynamic, QuantType
    ck = torch.load(checkpoint, map_location="cpu", weights_only=True)
    cfg = ck["cfg"]
    m = GPT(**cfg); m.load_state_dict(ck["state"]); m.eval()
    width = cfg["d"] // cfg["heads"]
    past = torch.zeros(cfg["layers"], 2, cfg["heads"], 3, width)
    f32 = os.path.join(out, "lm.f32.onnx")
    torch.onnx.export(m, (torch.randint(2, 100, (2, 5)), past, past), f32, input_names=["ids", "pk", "pv"],
                      output_names=["row", "k", "v"], dynamo=False, opset_version=17,
                      dynamic_axes={"ids": {0: "B", 1: "T"}, "pk": {1: "B", 3: "P"}, "pv": {1: "B", 3: "P"},
                                    "row": {0: "B"}, "k": {1: "B", 3: "PT"}, "v": {1: "B", 3: "PT"}})
    quantize_dynamic(f32, os.path.join(out, "lm.int8.onnx"), weight_type=QuantType.QInt8)
    os.remove(f32)
    return cfg, m


class Search:
    """MirzaLmPredictor's search, step for step (the words before read once, then one piece per beam on its cache)."""
    def __init__(s, session, sp, cfg, extra=""):
        s.run, s.sp, s.cfg = session, sp, cfg
        n = sp.get_piece_size()
        s.text = [sp.id_to_piece(i).lstrip("▁") if i > 1 else "" for i in range(n)]
        s.start = np.array([sp.id_to_piece(i).startswith("▁") for i in range(n)])
        s.ends = s.start.copy(); s.ends[1] = True
        s.valid = np.array([bool(t) and all(c.isalpha() or c == ZW or c in extra for c in t) for t in s.text])
        s.key = [t.replace(ZW, "") for t in s.text]
        s.masks = {}

    def allowed(s, rest, first):
        if (rest, first) not in s.masks:
            ok = np.array([s.start[i] == first and s.valid[i] and (not rest or (bool(k) and (k.startswith(rest) or rest.startswith(k))))
                           or (not first and s.text[i] == ZW) for i, k in enumerate(s.key)])
            s.masks[(rest, first)] = np.flatnonzero(ok)
        return s.masks[(rest, first)]

    def model(s, ids, pk, pv):
        return s.run.run(None, {"ids": np.array(ids, np.int64), "pk": pk, "pv": pv})

    def predict(s, ctx, prefix):
        c = s.cfg; width = c["d"] // c["heads"]
        base = ([1] + (s.sp.encode(" ".join(ctx)) if ctx else []))[-CONTEXT:]
        empty = np.zeros((c["layers"], 1, c["heads"], 0, width), np.float32)
        row, bk, bv = s.model([base], empty, empty)
        rows, tails = {(): row[0]}, {}
        beams, done = [(0.0, (), "")], {}
        for depth in range(DEPTH + 1):
            need = [t for _, t, _ in beams if t not in rows]
            if need:
                d = len(need[0])
                def stack(base_cache, which):
                    parts = [base_cache.repeat(len(need), 1)]
                    if d > 1: parts.append(np.concatenate([tails[t[:-1]][which] for t in need], 1))
                    return np.concatenate(parts, 3)
                row, k, v = s.model([[t[-1]] for t in need], stack(bk, 0), stack(bv, 1))
                for j, t in enumerate(need):
                    rows[t] = row[j]; tails[t] = (k[:, j:j + 1, :, len(base):], v[:, j:j + 1, :, len(base):])
            nxt = []
            for lp, toks, text in beams:
                row = rows[toks]; typed = text.replace(ZW, "")
                if toks and typed.startswith(prefix):
                    e = row[s.ends].astype(np.float64); end = lp + e.max() + math.log(np.exp(e - e.max()).sum())
                    if end > done.get(typed, (-1e9, ""))[0]: done[typed] = (end, text)
                if depth == DEPTH: continue
                among = s.allowed(prefix[len(typed):] if len(typed) < len(prefix) else "", not toks)
                # The BEAM best, best first; of equal ones the lower piece number first (as the keyboard's insertion).
                for i in among[np.lexsort((among, -row[among]))[:BEAM]]:
                    nxt.append((lp + float(row[i]), toks + (int(i),), text + s.text[i]))
            beams = sorted(nxt, key=lambda b: -b[0])[:BEAM]
            if not beams: break
        return [t for _, t in sorted(done.values(), key=lambda v: -v[0])[:3]]


def main():
    import onnxruntime as ort, sentencepiece as spm
    checkpoint, spm_model, test_text, out = sys.argv[1:5]
    extra = sys.argv[5] if len(sys.argv) > 5 else "'"
    os.makedirs(out, exist_ok=True)
    cfg, torch_model = export(checkpoint, out)
    sp = spm.SentencePieceProcessor(model_file=spm_model)
    with open(os.path.join(out, "pieces.tsv"), "w", encoding="utf-8") as f:
        for i in range(sp.get_piece_size()): f.write(f"{sp.id_to_piece(i)}\t{sp.get_score(i)}\n")
    o = ort.SessionOptions(); o.intra_op_num_threads = 1; o.inter_op_num_threads = 1
    session = ort.InferenceSession(os.path.join(out, "lm.int8.onnx"), o, providers=["CPUExecutionProvider"])
    rnd = random.Random(11)
    lines = [l.split() for l in open(test_text, encoding="utf-8") if len(l.split()) >= 3]
    lines = rnd.sample(lines, min(300, len(lines)))
    search = Search(session, sp, cfg, extra)
    golden = {"tokenize": [{"text": " ".join(l), "ids": sp.encode(" ".join(l))} for l in lines], "predict": []}
    for l in lines:
        i = rnd.randrange(1, len(l)); w = l[i]; k = rnd.randrange(0, min(len(w), 4))
        ctx = l[max(0, i - 8):i]
        golden["predict"].append({"ctx": ctx, "prefix": w[:k], "top3": search.predict(ctx, w[:k])})
    json.dump(golden, open(os.path.join(out, "golden.json"), "w", encoding="utf-8"), ensure_ascii=False)
    size = os.path.getsize(os.path.join(out, "lm.int8.onnx"))
    print(json.dumps({"cfg": cfg, "int8_bytes": size, "pieces": sp.get_piece_size(), "golden": len(lines)}))


if __name__ == "__main__":
    main()
