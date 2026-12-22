"""Exporta um checkpoint (openai-whisper) para os .onnx int8 que o app usa, com o script oficial do sherpa-onnx.

Uso: exportar.py <checkpoint.pt | base> <pasta de saída>
O script oficial (data/export/export-onnx.py, do repositório k2-fsa/sherpa-onnx) só aceita nomes de modelos;
aqui ele recebe o nosso checkpoint no lugar do "base" original. Arquitetura e tokens ficam iguais.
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
# o torch novo usa o exportador "dynamo" por padrão; o script oficial foi feito para o clássico
_export = torch.onnx.export
torch.onnx.export = lambda *a, **k: _export(*a, **{**k, "dynamo": False})
from whisper.model import disable_sdpa  # noqa: E402

with disable_sdpa():
    mod.main()
print("pronto:", [f for f in os.listdir(out) if f.endswith(".int8.onnx")])
