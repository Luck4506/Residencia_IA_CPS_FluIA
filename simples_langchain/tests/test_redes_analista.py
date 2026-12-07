from unittest.mock import Mock

import pytest

from demo_integracao import CASOS_MENU, PERFIS_INTEGRACAO, executar_fluxo
from ferramentas_analista import consultar_redes
from integracao_android import EntradaMonitor
from prototipo_analista import AgenteAnalista, Sintese, ler_json
from rede_pielot import prever_uso_dia_seguinte
from rede_sobrecarga import rotulo_da_formula


def entrada_demo():
    return ler_json(CASOS_MENU['6'][1])


def test_realiza_as_duas_inferencias():
    saida = consultar_redes(entrada_demo()['dados_redes'])

    assert saida['pielot']['status'] == 'estimativa'
    assert saida['pielot']['data_prevista'] == '2026-10-29'
    assert 0 <= saida['pielot']['previsao_minutos'] <= 1440
    assert saida['sobrecarga']['classe_heuristica'] in {'Baixo', 'Moderado', 'Alto'}
    assert 'não mede dano' in saida['sobrecarga']['limite']


def test_nao_inventa_dados_para_nenhuma_das_redes():
    assert {d['status'] for d in consultar_redes(None).values()} == {'sem_dados'}
    saida = consultar_redes({'pielot': {'historico': []}, 'sobrecarga': {'humor': 1}})
    assert {d['status'] for d in saida.values()} == {'indisponivel'}


def test_entrada_invalida_de_uma_rede_preserva_a_outra():
    entrada = entrada_demo()
    entrada['dados_redes']['pielot'] = []
    monitor = EntradaMonitor.model_validate(entrada)
    saida = consultar_redes(monitor.dados_redes)

    assert saida['pielot']['status'] == 'indisponivel'
    assert saida['sobrecarga']['classe_heuristica'] == 'Alto'


def test_nao_aceita_booleano_como_medida_da_poc():
    entradas = entrada_demo()['dados_redes']
    entradas['sobrecarga']['janela_foco_ativa'] = True
    saida = consultar_redes(entradas)

    assert saida['pielot']['status'] == 'estimativa'
    assert saida['sobrecarga']['status'] == 'indisponivel'


def test_pielot_nao_trata_dia_sem_cobertura_como_zero():
    historico = entrada_demo()['dados_redes']['pielot']['historico']
    historico[-1]['uso_total_minutos'] = None
    with pytest.raises(ValueError, match='incluindo o último'):
        prever_uso_dia_seguinte(historico)


def test_formula_original_tem_tres_classes():
    dados = entrada_demo()['dados_redes']['sobrecarga']
    assert rotulo_da_formula(dados) == 'Moderado'
    leve = {**dados, 'sono_horas': 8, 'divida_sono_3d': 0, 'estresse': 1,
            'tempo_distracao_min': 12, 'ratio_distracao': .1}
    intenso = {**dados, 'sono_horas': 4, 'divida_sono_3d': 4, 'estresse': 5,
               'humor': 1, 'janela_foco_ativa': 1}
    assert rotulo_da_formula(leve) == 'Baixo'
    assert rotulo_da_formula(intenso) == 'Alto'


def test_analista_recebe_rag_e_redes_sem_passar_por_cima_do_silencio():
    from datetime import datetime

    def responder(prompt, dados, esquema):
        assert esquema is Sintese
        assert all(v['status'] == 'estimativa' for v in dados['previsoes'].values())
        assert dados['previsoes']['sobrecarga']['classe_heuristica'] == 'Alto'
        trecho = next(t for t in dados['ctbia']['trechos'] if t['doi'] == '10.1371/journal.pone.0272416')
        assert trecho['pagina'] in (1, 18)
        return Sintese(sintese='Na pesquisa, os estudantes substituíram parte do uso por mensagens.', ids_ctbia=[trecho['id']],
                       avaliacao_uso='merece_atencao')

    propor = Mock()
    fluxo = executar_fluxo(
        EntradaMonitor.model_validate(entrada_demo()),
        agora=lambda: datetime.fromisoformat('2026-10-29T16:00:00-03:00'),
        analista=AgenteAnalista(responder),
        propor=propor,
        perfis=PERFIS_INTEGRACAO,
    )

    assert fluxo['diagnostico']['encaminhamento'] == 'bloqueado_por_limitacao_do_usuario'
    assert fluxo['diagnostico']['referencias_ctbia'][0]['doi'] == '10.1371/journal.pone.0272416'
    propor.assert_not_called()


def test_sobrecarga_alta_nao_substitui_o_parecer_da_llm():
    from datetime import datetime

    def responder(prompt, dados, esquema):
        assert dados['previsoes']['sobrecarga']['classe_heuristica'] == 'Alto'
        return Sintese(sintese='O contexto ainda é insuficiente.',
                       avaliacao_uso='inconclusivo', ids_ctbia=[])

    propor = Mock()
    resultado = executar_fluxo(
        EntradaMonitor.model_validate(entrada_demo()),
        agora=lambda: datetime.fromisoformat('2026-10-29T18:05:00-03:00'),
        analista=AgenteAnalista(responder),
        propor=propor,
        perfis=PERFIS_INTEGRACAO,
    )
    assert resultado['diagnostico']['avaliacao_uso'] == 'inconclusivo'
    assert resultado['diagnostico']['encaminhamento'] == 'parecer_sem_indicacao_para_acao'
    propor.assert_not_called()
