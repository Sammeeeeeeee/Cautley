"""Makes app/src/main/res/raw/finder, which finds the subject of a photo, out of two open models. Net.kt runs it.

    pip install onnx
    python3 tools/finder.py u2netp.onnx selfie.onnx app/src/main/res/raw/finder

U²-Netp finds what stands out: https://huggingface.co/BritishWerewolf/U-2-Netp (onnx/model.onnx)
MediaPipe's selfie model finds people: https://huggingface.co/onnx-community/mediapipe_selfie_segmentation (onnx/model.onnx)
"""
import struct
import sys

import numpy as np
import onnx
from onnx import helper, numpy_helper, shape_inference

ACTS = {"Relu": 1, "HardSwish": 2, "Sigmoid": 3}


def convert(path, end):
    """The steps that lead up to the weights called [end], which give the answer."""
    graph = shape_inference.infer_shapes(onnx.load(path)).graph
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
        act = 3 if n is last else ACTS.get(after[0].op_type, 0) if len(after) == 1 else 0
        most = np.abs(w).reshape(len(w), -1).max(1) / 32767
        most[most == 0] = 1
        step(after[0].output[0] if act and n is not last else n.output[0], 0, inputs, struct.pack(">HBBBBBBH", len(w), w.shape[2], stride, spread, pad, deep, act, w.shape[1])
             + most.astype(">f4").tobytes() + b.astype(">f4").tobytes() + np.round(w / most.reshape(-1, 1, 1, 1)).astype(">i2").tobytes())

    for n in graph.node:
        if n.output[0] not in needed: continue
        a = {x.name: helper.get_attribute_value(x) for x in n.attribute}
        if n.op_type == "Conv":
            joined = made.get(n.input[0])
            conv(n, joined.input if joined is not None and joined.op_type == "Concat" else n.input[:1], fixed[n.input[1]], fixed[n.input[2]],
                 a["strides"][0], a["dilations"][0], a["pads"][0], a["group"] > 1)
        # It only doubles the size of the answer. Its mean at the size before that will do.
        elif n.op_type == "ConvTranspose": conv(n, n.input[:1], fixed[n.input[1]].mean((2, 3), keepdims=True).transpose(1, 0, 2, 3), fixed[n.input[2]])
        elif n.op_type == "MaxPool": step(n.output[0], 1, n.input)
        elif n.op_type == "Resize":
            like = [s for s in measured(n.input[3]) if s != n.input[0]] or [k for k in index if size.get(k) == size[n.output[0]]]
            step(n.output[0], 2, [n.input[0], like[-1]])
        elif n.op_type == "ReduceMean": step(n.output[0], 3, n.input)
        elif n.op_type == "Mul": step(n.output[0], 4, n.input)
        elif n.op_type == "Add": step(n.output[0], 5, n.input)
    return struct.pack(">H", len(steps)) + b"".join(steps)


general, people, out = sys.argv[1:]
with open(out, "wb") as file:
    # Its second answer is half the size of the photo it is given, as good as its first, and takes less than half the work.
    file.write(convert(general, "side2.weight"))
    file.write(convert(people, "conv_transpose.weight"))
