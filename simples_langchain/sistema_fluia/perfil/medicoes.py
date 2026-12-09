"""Import legado de agente_analista.perfil.medicoes."""

from importlib import import_module
import sys

sys.modules[__name__] = import_module('agente_analista.perfil.medicoes')
