"""Import legado de agente_analista.rag.base."""

from importlib import import_module
import sys

sys.modules[__name__] = import_module('agente_analista.rag.base')
