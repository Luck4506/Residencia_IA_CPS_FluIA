"""Import legado de agente_analista.contratos."""

if __package__:
    from ._compat import redirecionar
else:
    from _compat import redirecionar

redirecionar(__name__, 'agente_analista.contratos')
