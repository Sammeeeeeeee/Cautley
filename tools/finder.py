"""Makes app/src/main/res/raw/finder, which finds what the clock can go behind, out of three open models. Net.kt runs it.

    pip install onnx onnxruntime pillow
    python3 tools/finder.py u2netp.onnx selfie.onnx midas_v21_small_256.onnx photos app/src/main/res/raw/finder

U²-Netp finds what stands out: https://huggingface.co/BritishWerewolf/U-2-Netp (onnx/model.onnx)
MediaPipe's selfie model finds people: https://huggingface.co/onnx-community/mediapipe_selfie_segmentation (onnx/model.onnx)
MiDaS says how near everything is: https://huggingface.co/Heliosoph/midas-small-onnx (midas_v21_small_256.onnx)
Its weights are rounded a lot, and a dozen [photos] of any kind show how to make up for that.
"""
import pathlib
import struct
import sys
import tempfile

import numpy as np
import onnx
import onnxruntime
from onnx import helper, numpy_helper, shape_inference
from PIL import Image

ACTS = {"Relu": 1, "HardSwish": 2, "Sigmoid": 3, "Clip": 4}


def convert(model, end, bits=lambda w: 16):
    """The steps that lead up to the weights called [end], which give the answer. [bits] says how many a weight gets."""
    graph = shape_inference.infer_shapes(model).graph
    fixed = {t.name: numpy_helper.to_array(t) for t in graph.initializer}
    size = {v.name: [d.dim_value for d in v.type.tensor_type.shape.dim][2:] for v in graph.value_info}
    made = {n.output[0]: n for n in graph.node}
    uses = {}
    for n in graph.node:
        for i in n.input: uses.setdefault(i, []).append(n)
    last = next(n for n in graph.node if end in n.input)
    needed, todo = set(), [last]
    while todo:
        n = todo.pop()
        if n.output[0] not in needed: needed.add(n.output[0]); todo += [made[i] for i in n.input if i in made]
    index, steps = {graph.input[0].name: 0}, []

    def measured(name):
        """What a size was read from."""
        n = made.get(name)
        return [] if n is None else [n.input[0]] if n.op_type == "Shape" else [s for i in n.input for s in measured(i)]

    def step(name, kind, inputs, more=b""):
        steps.append(struct.pack(f">BB{len(inputs)}H", kind, len(inputs), *(index[i] for i in inputs)) + more)
        index[name] = len(steps)

    def conv(n, inputs, w, b, stride=1, spread=1, pad=0, deep=False):
        after = uses.get(n.output[0], [])
        act = ACTS.get(after[0].op_type, 0) if len(after) == 1 else 3 if n is last else 0
        by, whole = rounded(w, bits(w))
        step(after[0].output[0] if act and n is not last else n.output[0], 0, inputs, struct.pack(">HBBBBBBBH", len(w), w.shape[2], stride, spread, pad, deep, act, 2 if bits(w) > 8 else 1, w.shape[1])
             + by.astype(">f4").tobytes() + b.astype(">f4").tobytes() + whole.astype(">i2" if bits(w) > 8 else "i1").tobytes())

    for n in graph.node:
        if n.output[0] not in needed or n.output[0] in index: continue
        a = {x.name: helper.get_attribute_value(x) for x in n.attribute}
        if n.op_type == "Conv":
            joined = made.get(n.input[0])
            conv(n, joined.input if joined is not None and joined.op_type == "Concat" else n.input[:1], fixed[n.input[1]], fixed[n.input[2]],
                 a["strides"][0], a["dilations"][0], a["pads"][0], a["group"] > 1)
        # It only doubles the size of the answer. Its mean at the size before that will do.
        elif n.op_type == "ConvTranspose": conv(n, n.input[:1], fixed[n.input[1]].mean((2, 3), keepdims=True).transpose(1, 0, 2, 3), fixed[n.input[2]])
        elif n.op_type == "MaxPool": step(n.output[0], 1, n.input)
        elif n.op_type == "Resize" and a["coordinate_transformation_mode"] == b"align_corners": step(n.output[0], 6, n.input[:1])
        elif n.op_type == "Resize" and n.input[2] in fixed: step(n.output[0], 7, n.input[:1])
        elif n.op_type == "Resize":
            like = [s for s in measured(n.input[3]) if s != n.input[0]] or [k for k in index if size.get(k) == size[n.output[0]]]
            step(n.output[0], 2, [n.input[0], like[-1]])
        elif n.op_type == "ReduceMean": step(n.output[0], 3, n.input)
        elif n.op_type == "Mul": step(n.output[0], 4, n.input)
        elif n.op_type == "Add": step(n.output[0], 5, n.input)
        elif n.op_type == "Relu": step(n.output[0], 8, n.input)
    return struct.pack(">H", len(steps)) + b"".join(steps)


def rounded(w, bits):
    """Whole numbers of so many [bits], and what to multiply each channel with. A few weights may be cut off if that is better for the rest."""
    most = 2 ** (bits - 1) - 1
    flat = w.reshape(len(w), -1)
    full = np.abs(flat).max(1, keepdims=True)
    full[full == 0] = 1
    tries = [full * part / most for part in (np.linspace(.35, 1, 14) if bits < 8 else [1])]
    lost = np.stack([((np.clip(np.round(flat / by), -most, most) * by - flat) ** 2).sum(1) for by in tries]).argmin(0)
    by = np.stack(tries)[lost, np.arange(len(w))]
    return by[:, 0], np.clip(np.round(flat / by), -most, most).reshape(w.shape)


def depth(path, photos):
    """MiDaS without what it does to the photo first, and with every mean as it was before the weights were [rounded]."""
    model = onnx.load(path)
    for d, n in zip(model.graph.input[0].type.tensor_type.shape.dim[2:], (416, 192)): d.dim_value = n
    del model.graph.value_info[:]
    for i, d in enumerate(model.graph.output[0].type.tensor_type.shape.dim): d.dim_param = f"o{i}"
    how = onnxruntime.SessionOptions()
    how.graph_optimization_level = onnxruntime.GraphOptimizationLevel.ORT_ENABLE_BASIC
    with tempfile.NamedTemporaryFile(suffix=".onnx") as plain:
        how.optimized_model_filepath = plain.name
        onnxruntime.InferenceSession(model.SerializeToString(), how)
        model = onnx.load(plain.name)
    fixed = {t.name: t for t in model.graph.initializer}
    convs = [n for n in model.graph.node if n.op_type == "Conv"]
    for i, n in enumerate(convs):
        if len(n.input) > 2: continue
        n.input.append(f"none{i}")
        fixed[f"none{i}"] = numpy_helper.from_array(np.zeros(fixed[n.input[1]].dims[0], np.float32), f"none{i}")
        model.graph.initializer.append(fixed[f"none{i}"])
        fixed[f"none{i}"] = model.graph.initializer[-1]
    seen = [np.asarray(Image.open(p).convert("RGB").resize((192, 416), Image.BOX), np.float32).transpose(2, 0, 1)[None] / 255 for p in sorted(pathlib.Path(photos).iterdir())]

    def means(of):
        probe = onnx.ModelProto()
        probe.CopyFrom(model)
        del probe.graph.output[:]
        for n in of:
            probe.graph.node.append(helper.make_node("ReduceMean", [n.output[0]], [n.output[0] + "_mean"], axes=[0, 2, 3], keepdims=0))
            probe.graph.output.append(helper.make_tensor_value_info(n.output[0] + "_mean", 1, None))
        run = onnxruntime.InferenceSession(probe.SerializeToString())
        return [np.mean(of, 0) for of in zip(*(run.run(None, {model.graph.input[0].name: photo}) for photo in seen))]

    before = dict(zip([n.output[0] for n in convs], means(convs)))
    for n in convs:
        t = fixed[n.input[1]]
        w = numpy_helper.to_array(t)
        by, whole = rounded(w, squeezed(w))
        t.CopyFrom(numpy_helper.from_array((by.reshape(-1, 1, 1, 1) * whole).astype(np.float32), t.name))
    # In order, for each shift goes on into the layers after it.
    for i in range(0, len(convs), 4):
        for _ in range(2):
            for n, now in zip(convs[i:i + 4], means(convs[i:i + 4])):
                t = fixed[n.input[2]]
                t.CopyFrom(numpy_helper.from_array(numpy_helper.to_array(t) + (before[n.output[0]] - now).astype(np.float32), t.name))
    convs[0].input[0] = model.graph.input[0].name
    return model


def squeezed(w):
    """Most of MiDaS is in a few wide layers that see 6 by 13 pixels. The thin ones take next to no room, and need to be exact."""
    return 16 if w.shape[1] == 1 or w.size < 4000 else 4 if w.shape[2] == 3 and w.shape[1] >= 128 else 7


if __name__ == "__main__":
    general, people, near, photos, out = sys.argv[1:]
    model = depth(near, photos)
    with open(out, "wb") as file:
        # Its second answer is half the size of the photo it is given, as good as its first, and takes less than half the work.
        file.write(convert(onnx.load(general), "side2.weight"))
        file.write(convert(onnx.load(people), "conv_transpose.weight"))
        file.write(convert(model, next(n for n in reversed(model.graph.node) if n.op_type == "Conv").input[1], squeezed))
