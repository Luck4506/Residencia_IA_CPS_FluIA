"""Import legado de agente_analista.rag.ingestao."""

from importlib import import_module
import sys

if __name__ == '__main__':
    from pathlib import Path
    from runpy import run_module

    sys.path.insert(0, str(Path(__file__).resolve().parents[3]))
    run_module('agente_analista.rag.ingestao', run_name='__main__')
else:
    sys.modules[__name__] = import_module('agente_analista.rag.ingestao')
