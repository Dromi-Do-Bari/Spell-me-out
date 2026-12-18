"""Export the upstream S0 model and fine-tune its Cyrillic counterpart on CPU."""
import argparse
import hashlib
import json
import math
from pathlib import Path
import random
import re
import struct
import time
import urllib.request

import numpy as np
from safetensors.torch import load_file
import torch
from torch.nn import functional as F

REV = 'f0d393261beae7d8d9214c6830b83f1c7a862eb0'
FILES = {
    'model/model.safetensors': '562465770eabbbcd39762d4788c69e386bd2797ad03220cd4a5dbc37f47a2beb',
    'model/tokenizer.json': 'c47ba93d9f0c49e69788e99cdb7d2e58c4deda35466d9b98637d1dd4906aa715',
    'packed/words.txt': '63e534b6c305df7672bb4dbebc90d137a270da37f5c6429a3779a62474d282ee',
}
CACHE = Path('/tmp/weights')
LETTERS = 'абвгдеёжзийклмнопрстуфхцчшщъыьэюя'
# Seed the tied input/output embeddings from roughly similar English sounds.
SEEDS = 'abvgdeojziyklmnoprstufhcqsxwyxeua'
PARTS = ('input_layernorm', 'self_attn.q_proj', 'self_attn.k_proj', 'self_attn.v_proj',
         'self_attn.o_proj', 'post_attention_layernorm', 'mlp.gate_proj',
         'mlp.up_proj', 'mlp.down_proj')


def original():
    CACHE.mkdir(exist_ok=True)
    for name, digest in FILES.items():
        dest = CACHE / Path(name).name
        if not dest.exists():
            urllib.request.urlretrieve(
                f'https://huggingface.co/makes-sense/keyboard-36kb/resolve/{REV}/{name}', dest)
        if hashlib.sha256(dest.read_bytes()).hexdigest() != digest:
            raise ValueError(f'Bad checksum: {dest}')
    state = load_file(CACHE / 'model.safetensors')
    toks = json.loads((CACHE / 'tokenizer.json').read_text())['model']['vocab']
    alphabet = ''.join(k if len(k) == 1 else '\0' for k in sorted(toks, key=toks.get))
    layers = [state[f'model.layers.{i}.{k}.weight'] for i in range(5) for k in PARTS]
    params = [state['model.embed_tokens.weight'], *layers, state['model.norm.weight']]
    assert sum(x.numel() for x in params) == 35856
    return alphabet, params


def export(name, alphabet, weights):
    with open(Path('assets') / (name + '.bin'), 'wb') as out:
        out.write(struct.pack('>II', 0x534d4f31, len(alphabet)))
        out.write(alphabet.encode('utf-16-be'))
        for x in weights:
            out.write(x.detach().numpy().astype('>f4').tobytes())


def forward(ids, weights, rot):
    def norm(x, gain):
        return x * torch.rsqrt(x.square().mean(-1, keepdim=True) + 1e-6) * gain

    def rope(x):
        a, b = x.chunk(2, dim=-1)
        return x * rot[0] + torch.cat((-b, a), dim=-1) * rot[1]

    x = F.embedding(ids, weights[0])
    for i in range(1, 46, 9):
        n1, q, k, v, o, n2, gate, up, down = weights[i:i+9]
        y = norm(x, n1)
        qkv = F.linear(y, torch.cat([q, k, v])).view(*ids.shape, 3, 4, 6)
        q, k, v = qkv.transpose(1, 3).unbind(2)
        att = F.scaled_dot_product_attention(rope(q), rope(k), v, is_causal=True)
        x = x + F.linear(att.transpose(1, 2).reshape_as(x), o)
        g, u = F.linear(norm(x, n2), torch.cat([gate, up])).chunk(2, dim=-1)
        x = x + F.linear(F.silu(g) * u, down)
    return F.linear(norm(x, weights[-1]), weights[0])


def prepare(path, alphabet):
    chars = {c: i for i, c in enumerate(alphabet)}
    lines = []
    with open(path, encoding='utf8') as f:
        for line in f:
            s = re.sub('[^а-яё .,!?-]+', ' ', line.lower())
            s = ' '.join(s.split())
            if len(s) >= 6:
                lines.append(s)
    lines = sorted(set(lines))
    random.shuffle(lines)
    print(len(lines), 'unique lines')
    def encode(strings):
        return torch.tensor([chars[c] for c in ' '.join(strings)], dtype=torch.long)
    # Reserve whole sentences before sampling contiguous character windows.
    return encode(lines[2000:]), encode(lines[:2000])


def train(args, alphabet, params):
    torch.manual_seed(42)
    random.seed(42)
    torch.set_num_threads(args.threads)
    assert len(SEEDS) == len(LETTERS)
    mapped = params[0][[alphabet.index(c) for c in SEEDS]]
    params[0] = torch.cat([params[0][:17], mapped + torch.randn_like(mapped) * 0.015])
    ru = alphabet[:17] + LETTERS
    train_ids, test_ids = prepare(args.corpus, ru)
    print('Train and held-out chars:', len(train_ids), len(test_ids))
    params = [torch.nn.Parameter(x) for x in params]
    opt = torch.optim.AdamW(params, betas=(0.9, 0.98), foreach=True)
    width = 32
    steps = torch.arange(width)
    angles = steps[:, None] * (100.0 ** (-torch.arange(3) / 3.0))
    rot = (angles.cos().repeat(1, 2), angles.sin().repeat(1, 2))
    def loss(batch):
        logits = forward(batch[:, :-1], params, rot)
        return F.cross_entropy(logits.flatten(0, 1), batch[:, 1:].reshape(-1))

    valid = test_ids[:(len(test_ids)//(width+1))*(width+1)].view(-1, width+1)
    start = time.monotonic()
    for i in range(args.steps + 1):
        if i in (0, 100, args.steps) or i % 500 == 0:
            with torch.no_grad():
                bpc = sum(loss(b).item() * len(b) for b in valid.split(128)) / len(valid) / math.log(2)
                print('step', i, 'held-out bits/char', round(bpc, 4),
                      'elapsed', round(time.monotonic()-start, 1))
            export('ru', ru, params)
        if i == args.steps:
            break
        rate = 0.003 * min(1, (i+1) / 150) * (0.55 + 0.45 * math.cos(math.pi * i / args.steps))
        opt.param_groups[0]['lr'] = rate
        idx = torch.randint(len(train_ids)-width, (64, 1)) + torch.arange(width+1)
        opt.zero_grad(set_to_none=True)
        loss(train_ids[idx]).backward()
        torch.nn.utils.clip_grad_norm_(params, 1)
        opt.step()


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--corpus')
    parser.add_argument('--steps', type=int, default=9000)
    parser.add_argument('--threads', type=int, default=3)
    args = parser.parse_args()
    alphabet, params = original()
    export('en', alphabet, params)
    if args.corpus:
        train(args, alphabet, params)
