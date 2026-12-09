"""Redireciona os imports de quem ainda usa PYTHONPATH=simples_langchain."""

from importlib import import_module
from pathlib import Path
import sys

raiz = str(Path(__file__).resolve().parents[1])
if raiz not in sys.path:
    sys.path.insert(0, raiz)


def redirecionar(nome: str, destino: str) -> None:
    sys.modules[nome] = import_module(destino)
