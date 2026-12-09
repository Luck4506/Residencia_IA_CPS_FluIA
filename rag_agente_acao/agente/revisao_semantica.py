"""Import legado de agente_acao.revisao_semantica."""

from importlib import import_module
import sys

sys.modules[__name__] = import_module('agente_acao.revisao_semantica')
