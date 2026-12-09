"""Import legado de agente_acao.integracao_analista."""

if __package__:
    from ._compat import redirecionar
else:
    from _compat import redirecionar

if __name__ == '__main__':
    from agente_acao.integracao_analista import main

    main()
else:
    redirecionar(__name__, 'agente_acao.integracao_analista')
