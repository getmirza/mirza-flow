"""Halve a LiteRT model file: store its weights at half precision.

This is LiteRT's standard "float16 weights" form: every constant float32 tensor is
stored as float16, and a DEQUANTIZE step in front of its users turns it back into
float32 when the model is loaded. The arithmetic stays float32, so any phone runs it;
only the weights lose a little precision (checked with bench.py afterwards).

Needs `schema_generated.py`, which onnx2tf writes next to its output.

usage: python fp16_weights.py <schema_generated.py dir> <in.tflite> <out.tflite>
"""

import sys

import flatbuffers
import numpy as np

FLOAT32, FLOAT16 = 0, 1  # TensorType
DEQUANTIZE = 6  # BuiltinOperator
MIN_ELEMENTS = 16  # leave tiny constants (shapes, scalars) as they are


def main(schema_dir, in_path, out_path):
    sys.path.insert(0, schema_dir)
    import schema_generated as tfl

    with open(in_path, "rb") as f:
        model = tfl.ModelT.InitFromPackedBuf(bytearray(f.read()), 0)

    # The op-code list entry for DEQUANTIZE (version 3 understands float16 input).
    code = tfl.OperatorCodeT()
    code.builtinCode = code.deprecatedBuiltinCode = DEQUANTIZE
    code.version = 3
    model.operatorCodes.append(code)
    dequantize_index = len(model.operatorCodes) - 1

    empty_buffer = 0  # buffer 0 is always the empty one
    converted = 0
    for graph in model.subgraphs:
        new_ops = []
        for index, tensor in enumerate(list(graph.tensors)):
            buffer = model.buffers[tensor.buffer]
            if tensor.type != FLOAT32 or buffer.data is None:
                continue
            values = np.frombuffer(bytes(bytearray(buffer.data)), dtype=np.float32)
            if values.size < MIN_ELEMENTS:
                continue
            # A new float16 constant holds the data...
            half = tfl.BufferT()
            half.data = np.frombuffer(values.astype(np.float16).tobytes(), dtype=np.uint8)
            model.buffers.append(half)
            stored = tfl.TensorT()
            stored.shape = tensor.shape
            stored.type = FLOAT16
            stored.buffer = len(model.buffers) - 1
            stored.name = (tensor.name or b"w") + b"/fp16"
            graph.tensors.append(stored)
            # ...and the original tensor becomes the DEQUANTIZE step's result.
            buffer.data = None  # drop the float32 copy
            tensor.buffer = empty_buffer
            op = tfl.OperatorT()
            op.opcodeIndex = dequantize_index
            op.inputs = [len(graph.tensors) - 1]
            op.outputs = [index]
            new_ops.append(op)
            converted += 1
        graph.operators = new_ops + list(graph.operators)  # constants first, users after

    builder = flatbuffers.Builder(1024)
    builder.Finish(model.Pack(builder), file_identifier=b"TFL3")
    with open(out_path, "wb") as f:
        f.write(builder.Output())
    print(f"{converted} weight tensors -> float16; wrote {out_path}")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2], sys.argv[3])
