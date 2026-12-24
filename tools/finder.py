"""Makes app/src/main/res/raw/finder, which says how near everything in a photo is, out of Depth Anything V2 (the small one). Net.kt runs it.

    pip install torch transformers pillow
    python3 tools/finder.py photos app/src/main/res/raw

The model: https://huggingface.co/depth-anything/Depth-Anything-V2-Small-hf
Its weights are rounded to 5 or 6 bits, and a dozen [photos] of any kind show how to make up for that. This is GPTQ: https://arxiv.org/abs/2210.17323
It also looks at each wallpaper that comes with the launcher, so that the phone does not have to.
"""
import pathlib
import sys

import numpy as np
import torch
from PIL import Image
from torch import nn
from transformers import AutoModelForDepthEstimation

MIDDLE, RANGE = torch.tensor([.485, .456, .406]).view(3, 1, 1), torch.tensor([.229, .224, .225]).view(3, 1, 1)
SHORT = 196


def seen(path):
    """As Finder.kt shows it to the network."""
    photo = Image.open(path).convert("RGB")
    by = SHORT / 14 / min(photo.size)
    photo = photo.resize([round(side * by) * 14 for side in photo.size], Image.BOX)
    return ((torch.tensor(np.asarray(photo)).permute(2, 0, 1) / 255 - MIDDLE) / RANGE)[None]


def scale(w, bits):
    """What to multiply whole numbers of so many [bits] with, for each row. A few weights may be cut off if that is better for the rest."""
    most = 2 ** (bits - 1) - 1
    full = w.abs().amax(1, keepdim=True).clamp(min=1e-9)
    tries = [full * part / most for part in (np.linspace(.3, 1, 29) if bits < 7 else [1])]
    lost = torch.stack([(((w / by).round().clamp(-most, most) * by - w) ** 2).sum(1) for by in tries]).argmin(0)
    return torch.stack(tries)[lost, torch.arange(len(w))]


def rounded(w, bits, seen=None):
    """Whole numbers for [w], and their scale. Where it is known what is [seen] together, each column makes up for what was lost in those before it."""
    most, by = 2 ** (bits - 1) - 1, scale(w, bits)
    if seen is None: return by[:, 0], (w / by).round().clamp(-most, most)
    w, seen, by = w.double(), seen.double(), by[:, 0].double()
    order = torch.argsort(seen.diag(), descending=True)
    w, seen = w[:, order], seen[order][:, order]
    seen += torch.eye(len(seen)) * .01 * seen.diag().mean()
    share = torch.linalg.cholesky(torch.cholesky_inverse(torch.linalg.cholesky(seen)), upper=True)
    whole = torch.zeros_like(w)
    for i in range(w.shape[1]):
        whole[:, i] = (w[:, i] / by).round().clamp(-most, most)
        w[:, i:] -= ((w[:, i] - whole[:, i] * by) / share[i, i])[:, None] * share[i, i:]
    return by.float(), whole[:, torch.argsort(order)].float()


def squeeze(model, photos):
    """Rounds every layer, in order, and says what it became."""
    became = {}

    def put(layer, w, by, whole):
        became[layer] = by, whole
        w.copy_((by[:, None] * whole).reshape(w.shape))

    for block in model.backbone.encoder.layer:
        layers = [layer for layer in block.modules() if isinstance(layer, nn.Linear)]
        sums = {layer: [0, 0] for layer in layers}

        def look(layer, given, _):
            x = given[0].reshape(-1, given[0].shape[-1])
            sums[layer][0] += x.T @ x / len(x) / len(photos)
            sums[layer][1] += x.mean(0) / len(photos)

        hooks = [layer.register_forward_hook(look) for layer in layers]
        for photo in photos: model(photo)
        for hook in hooks: hook.remove()
        for layer in layers:
            before = layer.weight.clone()
            put(layer, layer.weight, *rounded(before, 5, sums[layer][0]))
            layer.bias += (before - layer.weight) @ sums[layer][1]
    for layer in model.modules():
        if isinstance(layer, nn.ConvTranspose2d): layer.weight.data = layer.weight.transpose(0, 1).contiguous()
        if isinstance(layer, (nn.Conv2d, nn.ConvTranspose2d)): put(layer, layer.weight, *rounded(layer.weight.flatten(1), 6 if layer.weight.numel() > 30000 else 8))
        if isinstance(layer, nn.ConvTranspose2d): layer.weight.data = layer.weight.transpose(0, 1).contiguous()
    return became


def written(model, became):
    """All of it, in the order Net.kt reads it."""
    out = []

    def floats(of): out.append(of.detach().numpy().astype(">f4").tobytes())

    def lens(layers, by=1):
        """Several at once count as one. What comes [by] is part of its scale."""
        layers = layers if isinstance(layers, list) else [layers]
        floats(torch.cat([became[it][0] for it in layers]) * by)
        floats(torch.cat([it.bias if it.bias is not None else torch.zeros(len(became[it][0])) for it in layers]) * by)
        out.extend(became[it][1].numpy().astype("i1").tobytes() for it in layers)

    def even(norm):
        floats(norm.weight)
        floats(norm.bias)

    def wider(layer):
        """Makes a square of [side] by [side] pixels out of each. For Net.kt that is so many pictures, one for each place in the square."""
        by, whole = became[layer]
        side = layer.kernel_size[0]
        floats(by.repeat_interleave(side * side))
        floats(layer.bias.repeat_interleave(side * side))
        out.append(whole.reshape(len(by), -1, side * side).transpose(1, 2).numpy().astype("i1").tobytes())

    ends, neck, head = model.backbone, model.neck, model.head
    lens(ends.embeddings.patch_embeddings.projection)
    places = ends.embeddings.position_embeddings[0]
    floats(ends.embeddings.cls_token[0, 0] + places[0])
    by, whole = rounded(places[1:].T, 8)
    floats(by)
    out.append(whole.numpy().astype("i1").tobytes())
    for block in ends.encoder.layer:
        look = block.attention
        even(block.norm1)
        lens([look.q_proj, look.k_proj, look.v_proj])
        lens(look.o_proj, block.layer_scale1.lambda1)
        even(block.norm2)
        lens(block.mlp.fc1)
        lens(block.mlp.fc2, block.layer_scale2.lambda1)
    even(ends.layernorm)
    for i, layer in enumerate(neck.reassemble_stage.layers):
        lens(layer.projection)
        if i < 2: wider(layer.resize)
        if i == 3: lens(layer.resize)
        lens(neck.convs[i])
    for i, layer in enumerate(neck.fusion_stage.layers):
        # There is nothing yet to join the first with.
        for unit in ([layer.residual_layer1] if i else []) + [layer.residual_layer2]:
            lens(unit.convolution1)
            lens(unit.convolution2)
        lens(layer.projection)
    for layer in (head.conv1, head.conv2, head.conv3): lens(layer)
    return b"".join(out)


if __name__ == "__main__":
    photos, raw = map(pathlib.Path, sys.argv[1:])
    with torch.no_grad():
        model = AutoModelForDepthEstimation.from_pretrained("depth-anything/Depth-Anything-V2-Small-hf").eval()
        became = squeeze(model, [seen(path) for path in sorted(photos.iterdir())])
        (raw / "finder").write_bytes(written(model, became))
        for wall in sorted(raw.glob("*.webp")):
            if wall.stem.endswith("_near"): continue
            near = model(seen(wall)).predicted_depth[0]
            near = (near - near.min()) / (near.max() - near.min()) * 255
            Image.fromarray(near.round().numpy().astype(np.uint8)).save(raw / f"{wall.stem}_near.webp", quality=90)
