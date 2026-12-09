"""Import legado de agente_acao.prompts."""

from importlib import import_module
import sys

sys.modules[__name__] = import_module('agente_acao.prompts')
