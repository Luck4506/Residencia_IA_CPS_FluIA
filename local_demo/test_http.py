"""Testes HTTP em loopback. Uso, modelos de texto e evidência da Ação são fictícios."""

from contextlib import contextmanager
from datetime import datetime, timedelta, timezone
from functools import partial
import json
import os
from pathlib import Path
from tempfile import TemporaryDirectory
from threading import Thread
from unittest import TestCase
from urllib.error import HTTPError
from urllib.request import ProxyHandler, Request, build_opener
from uuid import uuid4

from agente_analista.agente import AgenteAnalista, Avaliacao, Sintese
from agente_analista.perfil.cadastro import BasePerfisLocal
from agente_analista.perfil.checkins import RespostasCheckin

from .occurrence import PedidoAnalise
from .service import Configuracao, analisar, configurar

from .server import criar_servidor


PACOTE = 'com.exemplo.estudo'


def configuracao(**mudancas):
    return {
        'pacote': PACOTE, 'limite': None, 'estudo': True, 'preservar_mensagens': True,
        'manter_apps': True, 'reducao_gradual': False, 'analisar': True, 'acao': True,
        'checkins': True, 'personalizar': True, 'repassar_checkins': True,
        'historico': True, 'repassar_historico': True, 'pielot': True, 'sobrecarga': True,
        **mudancas,
    }


def pedido(**mudancas):
    agora = datetime.now(timezone.utc) - timedelta(seconds=1)
    inicio = agora - timedelta(minutes=30)
    return {
        'requestId': str(uuid4()), 'consentimento_envio': True, 'fuso': 'UTC',
        'solicitado_em': agora.isoformat(),
        'tipo': 'interrupcoes_estudo',
        'uso': {
            'schemaVersion': 1, 'status': 'success', 'source': 'SIMULATED', 'precision': 'simulated',
            'requestedPeriod': {'start': inicio.isoformat(), 'end': agora.isoformat(), 'endExclusive': True},
            'collectedAt': agora.isoformat(), 'eventsStatus': 'OBSERVED_COVERAGE_UNKNOWN',
            'eventsCoverage': 'unknown', 'openingCountMethod': 'observed_package_transitions_v1',
            'filter': 'foregroundTimeMs > 0', 'warnings': [],
            'apps': [{
                'packageName': PACOTE, 'appName': 'App fictício', 'foregroundTimeMs': 1000,
                'category': None, 'lastTimeUsed': None, 'observedForegroundEntries': 3,
                'firstObservedOpeningAt': inicio.isoformat(),
            }],
        },
        **mudancas,
    }


def responder(_prompt, dados, esquema, *, fundamentada=True):
    if esquema is Sintese:
        return Sintese(
            avaliacao_uso='merece_atencao', sintese=dados['frase_do_evento'], ids_ctbia=[],
        )
    assert esquema is Avaliacao
    assert list(dados['evidencias_recuperadas']) == ['FIXTURE-1']
    return Avaliacao(
        pertinente=True, fundamentada=fundamentada, respeita_perfil=True,
        justificativa='Julgamento simulado para testar a integração.',
    )


def propor(_entrada):
    trecho = {'id': 'FIXTURE-1', 'texto': 'No estudo, pode-se escolher uma parte sem celular e preservar mensagens importantes.'}
    return {'orientacao': {
        'estrategia': 'Organizar o estudo',
        'texto': 'Se quiser, reserve parte do estudo sem celular e mantenha acessíveis as comunicações importantes.',
        'referencia': trecho['id'], 'ferramenta': None,
    }}, [trecho], ''


@contextmanager
def servidor(*, fundamentos=True, acao=propor, real=False, analista=None, **opcoes):
    with TemporaryDirectory(prefix='fluia-http-') as tmp:
        diretorio = Path(tmp) / 'estado'
        if analista is None:
            analista = AgenteAnalista() if real else AgenteAnalista(partial(responder, fundamentada=fundamentos))
        with criar_servidor(diretorio, porta=0, analista=analista, propor=acao, simulado=True, **opcoes) as server:
            thread = Thread(target=server.serve_forever, daemon=True)
            thread.start()
            perfil = str(uuid4())
            token = (diretorio / 'bridge.key').read_text().strip()

            def post(path, payload, *, autenticado=True):
                request = Request(
                    f'http://127.0.0.1:{server.server_port}{path}',
                    data=json.dumps({'perfilId': perfil, **payload}).encode(),
                    headers={
                        'Content-Type': 'application/json',
                        **({'Authorization': f'Bearer {token}'} if autenticado else {}),
                    },
                    method='POST',
                )
                opener = build_opener(ProxyHandler({}))
                try:
                    with opener.open(request, timeout=300) as response:
                        return response.status, json.load(response)
                except HTTPError as error:
                    with error:
                        return error.code, json.load(error)

            try:
                yield post
            finally:
                server.shutdown()
                thread.join()


class DemoHTTPTest(TestCase):
    def test_aceita_e_guarda_desfecho_sem_adesao(self):
        with servidor() as post:
            self.assertEqual(post('/local/configuracao', configuracao())[0], 200)
            self.assertEqual(post('/local/checkin', {'fuso': 'UTC', 'respostas': {'sono_horas': 6.5}})[0], 200)
            self.assertEqual(post('/local/checkin', {'fuso': 'UTC', 'respostas': {'estresse': 4}})[0], 200)
            status, saida = post('/recommendations/local', pedido())
            self.assertEqual(status, 200)
            self.assertTrue(saida['simulado'])
            self.assertEqual(saida['status'], 'ok')
            self.assertEqual(saida['suggestions'][0]['chunkIds'], ['FIXTURE-1'])
            self.assertEqual(saida['sinais'], {'pielot': 'sem_dados', 'sobrecarga': 'sem_dados'})
            _, state = post('/local/estado', {'fuso': 'UTC'})
            self.assertEqual(len(state['checkins']), 1)
            evento, = state['historico']
            self.assertEqual(evento['revisao'], 'aceita')
            self.assertEqual(evento['adesao'], 'nao_verificado')
            self.assertNotIn('body', evento)

    def test_recusa_sem_divulgar_proposta(self):
        with servidor(fundamentos=False) as post:
            post('/local/configuracao', configuracao())
            status, saida = post('/recommendations/local', pedido())
            self.assertEqual(status, 200)
            self.assertEqual(saida['reason_code'], 'recusada')
            self.assertEqual(saida['suggestions'], [])
            _, state = post('/local/estado', {'fuso': 'UTC'})
            self.assertEqual(state['historico'][0]['revisao'], 'recusada')

    def test_recusa_efeito_pessoal_nao_medido(self):
        frases = (
            'Os acessos estão interferindo na sua capacidade de manter a atenção.',
            'Esta estratégia permitirá que você se concentre melhor.',
        )
        for frase in frases:
            with self.subTest(frase=frase):
                def alegar_efeito(entrada):
                    proposta, trechos, motivo = propor(entrada)
                    proposta['orientacao']['texto'] = frase
                    return proposta, trechos, motivo

                with servidor(acao=alegar_efeito) as post:
                    post('/local/configuracao', configuracao())
                    status, saida = post('/recommendations/local', pedido())
                    self.assertEqual(status, 200)
                    self.assertEqual(saida['reason_code'], 'recusada')
                    self.assertEqual(saida['suggestions'], [])

    def test_coleta_indisponivel_mantem_desfecho_sem_inventar_uso(self):
        with servidor() as post:
            post('/local/configuracao', configuracao())
            status, saida = post('/recommendations/local', pedido(uso={
                'schemaVersion': 1, 'status': 'error', 'message': 'Coleta fictícia indisponível.',
            }))
            self.assertEqual(status, 200)
            self.assertEqual(saida['reason_code'], 'falha')
            self.assertEqual(saida['suggestions'], [])
            _, state = post('/local/estado', {'fuso': 'UTC'})
            evento, = state['historico']
            self.assertFalse(evento['confirmado'])

    def test_autorizacao_e_escopo(self):
        with servidor() as post:
            self.assertEqual(post('/local/configuracao', configuracao(), autenticado=False)[0], 401)
            post('/local/configuracao', configuracao())
            self.assertEqual(post('/recommendations/local', pedido(consentimento_envio=False))[0], 403)
            invalido = pedido()
            invalido['uso']['apps'][0]['packageName'] = 'com.exemplo.outro'
            self.assertEqual(post('/recommendations/local', invalido)[0], 400)
            self.assertEqual(post('/local/configuracao', configuracao(
                analisar=False, acao=False, pielot=False, sobrecarga=False,
                repassar_checkins=False, repassar_historico=False, historico=False,
            ))[0], 200)
            self.assertEqual(post('/recommendations/local', pedido())[0], 403)
            _, state = post('/local/estado', {'fuso': 'UTC'})
            self.assertEqual(state['historico'], [])

    def test_falha_da_acao_e_exposta_sem_card(self):
        def falhar(_entrada):
            raise OSError('texto interno não deve vazar')
        with servidor(acao=falhar) as post:
            post('/local/configuracao', configuracao())
            status, saida = post('/recommendations/local', pedido())
            self.assertEqual(status, 200)
            self.assertEqual(saida['status'], 'error')
            self.assertEqual(saida['suggestions'], [])
            self.assertNotIn('texto interno', json.dumps(saida))

    def test_duplicata_e_revogacao_do_historico(self):
        with servidor() as post:
            post('/local/configuracao', configuracao())
            rodada = pedido()
            self.assertEqual(post('/recommendations/local', rodada)[1]['status'], 'ok')
            _, repetida = post('/recommendations/local', rodada)
            self.assertEqual(repetida['reason_code'], 'alerta_ja_registrado')
            self.assertEqual(repetida['suggestions'], [])
            post('/local/configuracao', configuracao(historico=False, repassar_historico=False))
            _, state = post('/local/estado', {'fuso': 'UTC'})
            self.assertEqual(state['historico'], [])

    def test_repassa_so_padrao_autorizado(self):
        with TemporaryDirectory(prefix='fluia-checkins-') as tmp:
            hoje = datetime.now(timezone.utc)
            instante = hoje - timedelta(days=2)
            base = BasePerfisLocal(Path(tmp) / 'perfis', agora=lambda: instante)
            perfil = str(uuid4())
            entradas = []

            def capturar(entrada):
                entradas.append(entrada)
                return propor(entrada)

            configurar(base, perfil, Configuracao.model_validate(configuracao()))
            respostas = RespostasCheckin(sono_horas=6.0, relato_usuario='RELATO FICTÍCIO DE TESTE')
            base.registrar_checkin(perfil, 'UTC', respostas)
            instante = hoje - timedelta(days=1)
            base.registrar_checkin(perfil, 'UTC', respostas)
            instante = hoje
            opcoes = {'analista': AgenteAnalista(responder), 'propor': capturar, 'simulado': True}
            analisar(base, perfil, PedidoAnalise.model_validate(pedido()), **opcoes)
            self.assertIn('em 2 de 2 dias com resposta', entradas[-1]['diagnostico'])
            self.assertNotIn('RELATO FICTÍCIO', json.dumps(entradas[-1], ensure_ascii=False))

            configurar(base, perfil, Configuracao.model_validate(configuracao(repassar_checkins=False)))
            analisar(base, perfil, PedidoAnalise.model_validate(pedido()), **opcoes)
            self.assertNotIn('CONTEXTO LONGITUDINAL AUTORIZADO', entradas[-1]['diagnostico'])

    def test_ollama_real_em_ocorrencia_ficticia(self):
        if os.getenv('FLUIA_TESTAR_OLLAMA') != '1':
            self.skipTest('Requer Ollama e índice da Ação preparados no Mac.')
        with servidor(acao=None, real=True) as post:
            post('/local/configuracao', configuracao())
            status, saida = post('/recommendations/local', pedido())
            self.assertEqual(status, 200)
            self.assertNotEqual(saida['status'], 'error')
            self.assertTrue(saida['simulado'])
            print('Resultado Ollama (coleta fictícia):', saida['reason_code'], saida['busca_analista'])
