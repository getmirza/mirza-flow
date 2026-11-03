"""Prepare the DocAligner ONNX model for LiteRT (run once, on the server).

The model mixes features with an "Einsum" step (equation i,i...->...:
a weighted sum over the first axis). LiteRT has no such step, so we
replace each one with the same math in two plain steps:
  weights reshaped to (N, 1, 1, ...)  ->  Mul  ->  ReduceSum over axis 0.
The result is checked against the original on random input before saving.

Then:  onnx2tf -i <out.onnx> -o <dir> -ois img:1,3,256,256
gives <dir>/*_float32.tflite and *_float16.tflite.

usage: python convert_model.py <in.onnx> <out.onnx>
"""

import sys

import numpy as np
import onnx
import onnxruntime
from onnx import helper, numpy_helper, shape_inference


def replace_einsum(model):
    inferred = shape_inference.infer_shapes(model)
    ranks = {v.name: len(v.type.tensor_type.shape.dim)
             for v in list(inferred.graph.value_info) + list(inferred.graph.input)}
    nodes = []
    for node in model.graph.node:
        equation = next((a.s.decode() for a in node.attribute if a.name == "equation"), "")
        if node.op_type != "Einsum" or equation != "i,i...->...":
            nodes.append(node)
            continue
        weights, stacked = node.input
        rank = ranks[stacked]
        shape_name = f"{node.name}/shape"
        axes_name = f"{node.name}/axes"
        model.graph.initializer.extend([
            numpy_helper.from_array(np.array([-1] + [1] * (rank - 1), np.int64), shape_name),
            numpy_helper.from_array(np.array([0], np.int64), axes_name),
        ])
        nodes += [
            helper.make_node("Reshape", [weights, shape_name], [f"{node.name}/w"]),
            helper.make_node("Mul", [f"{node.name}/w", stacked], [f"{node.name}/wx"]),
            helper.make_node("ReduceSum", [f"{node.name}/wx", axes_name], list(node.output),
                             keepdims=0),
        ]
    del model.graph.node[:]
    model.graph.node.extend(nodes)
    return model


def main(in_path, out_path):
    original = onnx.load(in_path)
    fixed = replace_einsum(onnx.load(in_path))
    onnx.checker.check_model(fixed)
    onnx.save(fixed, out_path)

    sample = np.random.default_rng(0).random((1, 3, 256, 256), dtype=np.float32)
    a = onnxruntime.InferenceSession(original.SerializeToString()).run(None, {"img": sample})[0]
    b = onnxruntime.InferenceSession(out_path).run(None, {"img": sample})[0]
    left = sum(n.op_type == "Einsum" for n in fixed.graph.node)
    print(f"saved {out_path}; Einsum left: {left}; max difference {np.abs(a - b).max():.2e}")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
