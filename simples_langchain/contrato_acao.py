"""Import legado de agente_acao.contratos."""

if __package__:
    from ._compat import redirecionar
else:
    from _compat import redirecionar

redirecionar(__name__, 'agente_acao.contratos')
