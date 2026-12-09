"""Import legado da recuperação hospedada da Ação."""

from importlib import import_module
from pathlib import Path
import sys


raiz = str(Path(__file__).resolve().parents[1])
if raiz not in sys.path:
    sys.path.insert(0, raiz)
sys.modules[__name__] = import_module("agente_acao.rag.recuperacao_hospedada")
