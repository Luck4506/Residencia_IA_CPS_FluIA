"""Import legado de agente_acao.modelos."""

from importlib import import_module
import sys

sys.modules[__name__] = import_module('agente_acao.modelos')
