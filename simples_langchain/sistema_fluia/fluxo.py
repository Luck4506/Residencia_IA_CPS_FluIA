"""Import legado de agente_analista.fluxo."""

from importlib import import_module
import sys

sys.modules[__name__] = import_module('agente_analista.fluxo')
