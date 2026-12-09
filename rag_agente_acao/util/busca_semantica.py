"""Import legado de agente_acao.rag.busca_semantica."""

from importlib import import_module
import sys

if __name__ == '__main__':
    from pathlib import Path
    from runpy import run_module

    sys.path.insert(0, str(Path(__file__).resolve().parents[2]))
    run_module('agente_acao.rag.busca_semantica', run_name='__main__')
else:
    sys.modules[__name__] = import_module('agente_acao.rag.busca_semantica')
