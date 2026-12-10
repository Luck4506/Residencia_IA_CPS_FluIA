"""Validação real em loopback com um cadastro descartável e entradas fictícias."""

import argparse
from datetime import datetime, timedelta, timezone
import json
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import ProxyHandler, Request, build_opener
from uuid import uuid4

from agente_analista.perfil.cadastro import BasePerfisLocal
from agente_analista.perfil.checkins import RespostasCheckin

from .scenarios import PORTA_CENARIOS, PORTA_VALIDACAO


FUSO = 'America/Sao_Paulo'
APP_TESTE = 'com.android.settings'
FOCO = {'duracao': 50, 'limite': 5}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--estado', required=True, type=Path)
    parser.add_argument('--validacao', action='store_true')
    args = parser.parse_args()
    porta = PORTA_VALIDACAO if args.validacao else PORTA_CENARIOS
    perfil = str(uuid4())
    chave = (args.estado / 'bridge.key').read_text().strip()
    http = build_opener(ProxyHandler({}))
    base = BasePerfisLocal(args.estado / 'perfis', agora=lambda: datetime.now(timezone.utc) - timedelta(days=1))

    def post(rota, dados, *, status=200):
        pedido = Request(
            f'http://127.0.0.1:{porta}{rota}',
            data=json.dumps({**dados, 'perfilId': perfil}).encode(),
            headers={'Content-Type': 'application/json', 'Authorization': f'Bearer {chave}'},
        )
        try:
            with http.open(pedido, timeout=300) as resposta:
                assert resposta.status == status, (rota, resposta.status)
                return json.load(resposta)
        except HTTPError as erro:
            if erro.code != status:
                raise
            return json.load(erro)

    configuracao = {
        'pacote': None, 'limite': None, 'estudo': False, 'preservar_mensagens': True, 'manter_apps': True,
        'reducao_gradual': False, 'analisar': True, 'monitor_automatico': True,
        'monitor_intervalo_min': 15, 'acao': True, 'checkins': True, 'personalizar': True,
        'repassar_checkins': False, 'historico': True, 'historico_medicoes': True,
        'repassar_historico': False, 'pielot': True, 'sobrecarga': True,
        'horario_habitual_dormir': '22:00', 'aplicativos_estudo_declarados': [APP_TESTE],
        'questionario': {'prioridade': ['night'], 'apoio': ['break']},
    }
    entrada = {'fuso': FUSO, 'pacote': APP_TESTE, 'foco': FOCO}

    def rodar(nome, *, comparacao=None):
        preparo = post('/local/cenarios/preparar', {**entrada, 'nome': nome})
        resposta = post(preparo['rota'], {**preparo['pedido'], 'cenario': True})
        assert resposta['simulado'] and resposta['cenario'], nome
        trace = resposta.get('diagnostico_teste') or {}
        linha = {
            'caso': nome, 'comparacao': comparacao, 'motivo': resposta['reason_code'],
            'parecer': trace.get('avaliacao_uso'), 'busca': resposta.get('busca_analista'),
            'sintese_validada': trace.get('sintese_validada'),
            'motivo_encaminhamento': trace.get('motivo_encaminhamento'),
            'contexto': trace.get('contexto_sintese'), 'sinais': trace.get('modelos'),
            'dias_na_sintese': trace.get('dias_historico_enviados_sintese'), 'historico': resposta['historico'],
            'acao': trace.get('acao'), 'revisao': trace.get('revisao'), 'aprovadas': len(resposta['suggestions']),
        }
        print(json.dumps(linha, ensure_ascii=False), flush=True)
        return preparo, resposta, trace

    estado = lambda: post('/local/estado', {'fuso': FUSO})
    reset = lambda: post('/local/cenarios/reset', {})
    assert estado() == {'cadastrado': False}
    assert post('/local/cenarios/preparar', {**entrada, 'nome': 'madrugada'}, status=403)
    assert estado() == {'cadastrado': False}
    try:
        post('/local/configuracao', {**configuracao, 'analisar': False, 'acao': False,
             'monitor_automatico': False, 'pielot': False, 'sobrecarga': False})
        post('/local/cenarios/preparar', {**entrada, 'nome': 'madrugada'}, status=403)
        post('/local/configuracao', configuracao)
        # Segundo dia só do perfil descartável. O de hoje passa pela rota normal do check-in.
        base.registrar_checkin(perfil, FUSO, RespostasCheckin(sono_horas=8, estresse=2))
        post('/local/checkin', {'fuso': FUSO, 'respostas': {'sono_horas': 5.5, 'estresse': 4}})
        antes = estado()
        cadastro_legado = json.loads((args.estado / 'perfis' / f'{perfil}.json').read_text())
        assert 'cenarios' not in cadastro_legado['monitor']
        preparo, primeira, trace = rodar('madrugada', comparacao='22:00')
        assert primeira['historico'] == {'registro_salvo': True, 'total': 1}
        assert primeira['sinais'] == {'pielot': 'estimativa', 'sobrecarga': 'sem_dados'}
        assert trace['sintese_validada']
        contexto = trace['contexto_sintese']
        assert contexto['horario_habitual_dormir'] == '22:00'
        assert contexto['apps_estudo'] == [APP_TESTE] and contexto['apps_trabalho'] == []
        assert contexto['checkins']['status'] == 'enviados'
        observado = contexto['horarios']
        inicio = datetime.fromisoformat(observado['inicio_local'])
        fim = datetime.fromisoformat(observado['fim_local'])
        referencia = datetime.fromisoformat(observado['referencia_habitual_local'])
        assert (inicio.hour, fim.hour, fim - inicio) == (0, 4, timedelta(hours=4))
        assert referencia.date() == inicio.date() - timedelta(days=1) and referencia.hour == 22
        serie = preparo['pedido']['pielot_android']['historico']
        assert [item['data'] for item in serie] == [(fim.date() - timedelta(days=i)).isoformat() for i in range(7, 0, -1)]
        assert sum(item['uso_total_minutos'] is not None for item in serie) == 5
        assert serie[-1]['uso_total_minutos'] is not None
        assert reset() == {'historico_limpo': True}
        apos = estado()
        assert apos == antes

        chaves_horario = {'horario_habitual_dormir', 'horarios'}
        horario_base = {k: observado[k] for k in ('fuso', 'inicio_local', 'fim_local', 'escopo')}

        for horario in ('08:00', None):
            post('/local/configuracao', {**configuracao, 'horario_habitual_dormir': horario})
            atual = estado()
            assert antes['checkins'] == atual['checkins'] and antes['padrao'] == atual['padrao']
            assert atual['configuracao'] == {**antes['configuracao'], 'horario_habitual_dormir': horario}
            outro_preparo, outra_resposta, outro_trace = rodar('madrugada', comparacao=horario or 'sem hora')
            assert {k: v for k, v in preparo['pedido'].items() if k != 'requestId'} == {
                k: v for k, v in outro_preparo['pedido'].items() if k != 'requestId'
            }
            outro_contexto = outro_trace['contexto_sintese']
            assert outro_contexto['horario_habitual_dormir'] == horario
            assert {k: v for k, v in contexto.items() if k not in chaves_horario} == {
                k: v for k, v in outro_contexto.items() if k not in chaves_horario
            }
            assert {k: outro_contexto['horarios'][k] for k in horario_base} == horario_base
            if horario:
                outra_referencia = datetime.fromisoformat(outro_contexto['horarios']['referencia_habitual_local'])
                assert outra_referencia.date() == inicio.date() and outra_referencia.hour == 8
            else:
                assert outro_contexto['horarios'] == horario_base
            assert outro_trace['sintese_validada']
            assert outro_trace['modelos'] == trace['modelos']
            assert outra_resposta['sinais'] == primeira['sinais']
            assert reset() == {'historico_limpo': True}

        # A finalidade e a autorização de personalização são testadas fora da comparação de hora.
        post('/local/configuracao', {**configuracao, 'aplicativos_estudo_declarados': [],
             'aplicativos_de_trabalho': [APP_TESTE], 'personalizar': False,
             'questionario': {'prioridade': ['work'], 'apoio': ['information']}})
        _, _, trabalho = rodar('madrugada')
        contexto_trabalho = trabalho['contexto_sintese']
        assert contexto_trabalho['apps_estudo'] == [] and contexto_trabalho['apps_trabalho'] == [APP_TESTE]
        assert contexto_trabalho['checkins'] == {'status': 'personalizacao_desativada', 'indicadores_enviados': {}}
        assert estado()['checkins'] == antes['checkins']

        post('/local/configuracao', {**configuracao, 'silencio': {
            'inicio_local': '22:00', 'fim_local': '06:00', 'fuso': FUSO, 'dias_da_semana': list(range(1, 8)),
        }})
        _, bloqueada, _ = rodar('madrugada')
        assert bloqueada['silencio_no_relogio_teste'] and not bloqueada['suggestions']

        post('/local/configuracao', configuracao)
        _, rotina, _ = rodar('rotina')
        assert rotina['sinais'] == {'pielot': 'sem_dados', 'sobrecarga': 'sem_dados'}
        for nome in ('diurno', 'foco', 'pos_foco', 'fim_durante'):
            fixture, resposta, trace = rodar(nome)
            assert resposta['historico']['registro_salvo']
            if nome == 'diurno':
                assert trace['dias_historico_enviados_sintese'] >= 1
            else:
                assert fixture['pedido']['fora_do_foco_ms'] == 600_000
        assert estado()['historico'] == [] and estado()['medicoes'] == []
        assert estado()['historico_cenarios']
        post('/local/configuracao', {**configuracao, 'checkins': False, 'personalizar': False})
        post('/local/checkin', {'fuso': FUSO, 'respostas': {'sono_horas': 6}}, status=400)
        _, _, sem_checkin = rodar('rotina')
        assert sem_checkin['contexto_sintese']['checkins'] == {
            'status': 'sem_consentimento', 'indicadores_enviados': {},
        }
        assert estado()['checkins'] == []
        print('Identidade única, recorte civil, preferências editadas, check-ins e isolamento confirmados.')
    finally:
        post('/local/perfil/excluir', {})


if __name__ == '__main__':
    main()
