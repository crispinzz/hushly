"""Exports a checkpoint (openai-whisper) to the int8 .onnx files the app uses, with the official sherpa-onnx script.

Usage: exportar.py <checkpoint.pt | base> <output folder>
The official script (data/export/export-onnx.py, from the k2-fsa/sherpa-onnx repository) only accepts model names;
here it gets our checkpoint in place of the original "base". Architecture and tokens stay the same.
"""
import importlib.util
import os
import sys

import whisper

HERE = os.path.dirname(os.path.abspath(__file__))

ckpt, out = sys.argv[1], os.path.abspath(sys.argv[2])
spec = importlib.util.spec_from_file_location("export_onnx", os.path.join(HERE, "data", "export", "export-onnx.py"))
mod = importlib.util.module_from_spec(spec)
spec.loader.exec_module(mod)
if ckpt != "base":
    path = os.path.abspath(ckpt)
    mod.load_model = lambda name: whisper.load_model(path, device="cpu")
os.makedirs(out, exist_ok=True)
os.chdir(out)
sys.argv = ["export-onnx.py", "--model", "base"]
import torch  # noqa: E402

torch.set_num_threads(1)
# recent torch uses the "dynamo" exporter by default; the official script was written for the classic one
_export = torch.onnx.export
torch.onnx.export = lambda *a, **k: _export(*a, **{**k, "dynamo": False})
from whisper.model import disable_sdpa  # noqa: E402

with disable_sdpa():
    mod.main()
print("done:", [f for f in os.listdir(out) if f.endswith(".int8.onnx")])
