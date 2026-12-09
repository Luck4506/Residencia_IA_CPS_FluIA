"""Import legado de agente_analista.diagnostico."""

if __package__:
    from ._compat import redirecionar
else:
    from _compat import redirecionar

redirecionar(__name__, 'agente_analista.diagnostico')
