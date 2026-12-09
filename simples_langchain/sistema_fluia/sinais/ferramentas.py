"""Import legado de agente_analista.sinais.ferramentas."""

from importlib import import_module
import sys

sys.modules[__name__] = import_module('agente_analista.sinais.ferramentas')
