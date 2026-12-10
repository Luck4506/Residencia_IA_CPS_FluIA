"""Testa a entrada HTTP de foco com dados fictícios e os mesmos agentes do monitor."""

from datetime import datetime, timedelta, timezone
from unittest import TestCase
from uuid import uuid4
from zoneinfo import ZoneInfo

from agente_analista.agente import AgenteAnalista

from .test_http import servidor
from .test_monitor import ROTA as ROTA_MONITOR, AgentesDeTeste, configuracao_monitor, pedido_monitor


ROTA = '/recommendations/local/foco'


def pedido_foco(**campos):
    now = datetime.now(timezone.utc)
    return {
        'requestId': str(uuid4()), 'consentimento_envio': True, 'fuso': 'UTC',
        'inicio': (now - timedelta(minutes=4)).isoformat(),
        'observado_ate': (now - timedelta(seconds=2)).isoformat(),
        'fim_planejado': (now + timedelta(minutes=6)).isoformat(),
        'fora_do_foco_ms': 190_000, 'limite_min': 3, 'eventos': 12, **campos,
    }


class FocusHTTPTest(TestCase):
    def test_mesmo_analista_dos_resumos_e_deduplicacao_sem_historico(self):
        atores = AgentesDeTeste()
        with servidor(analista=AgenteAnalista(atores.responder), acao=atores.propor) as post:
            post('/local/configuracao', configuracao_monitor(historico=False, repassar_historico=False))
            pedido = pedido_foco()
            status, resposta = post(ROTA, pedido)
            self.assertEqual(status, 200)
            self.assertEqual(resposta['status'], 'ok')
            self.assertTrue(resposta['simulado'])
            self.assertEqual(resposta['busca_analista'], 'hibrida')
            self.assertEqual(resposta['suggestions'][0]['kind'], 'monitor_foco')
            self.assertEqual(resposta['sinais'], {'pielot': 'sem_dados', 'sobrecarga': 'sem_dados'})
            self.assertEqual(atores.etapas, ['analista', 'acao', 'revisao'])
            self.assertEqual(post(ROTA, pedido)[1]['reason_code'], 'alerta_ja_registrado')
            self.assertEqual(atores.etapas, ['analista', 'acao', 'revisao'])

    def test_excesso_e_gatilho_e_revisao_pode_recusar(self):
        for resposta, motivo in (
            ('sem_indicacao', 'parecer_sem_indicacao_para_acao'),
            ('recusa', 'recusada'),
        ):
            with self.subTest(resposta=resposta):
                atores = AgentesDeTeste(resposta)
                with servidor(analista=AgenteAnalista(atores.responder), acao=atores.propor) as post:
                    post('/local/configuracao', configuracao_monitor())
                    self.assertEqual(post(ROTA, pedido_foco(fora_do_foco_ms=180_000))[1]['reason_code'], 'session_without_excess')
                    self.assertEqual(atores.etapas, [])
                    _, retorno = post(ROTA, pedido_foco())
                    self.assertEqual(retorno['reason_code'], motivo)
                    self.assertEqual(retorno['suggestions'], [])
                    post('/local/configuracao', configuracao_monitor(
                        analisar=False, monitor_automatico=False, acao=False, repassar_historico=False,
                        repassar_checkins=False, pielot=False, sobrecarga=False,
                    ))
                    self.assertEqual(post(ROTA, pedido_foco())[0], 403)

    def test_acao_pode_se_abster_sem_revisar_card_inexistente(self):
        atores = AgentesDeTeste()
        with servidor(
            analista=AgenteAnalista(atores.responder),
            acao=lambda _entrada: (None, [], 'Sem proposta sustentada.'),
        ) as post:
            post('/local/configuracao', configuracao_monitor())
            _, retorno = post(ROTA, pedido_foco())
            self.assertEqual(retorno['reason_code'], 'acao_sem_proposta')
            self.assertEqual(retorno['suggestions'], [])
            self.assertEqual(atores.etapas, ['analista'])

    def test_revogacao_durante_revisao_descarta_o_card(self):
        from agente_analista.agente import Avaliacao

        atores = AgentesDeTeste()

        def responder(prompt, dados, esquema):
            if esquema is Avaliacao:
                status, _ = post('/local/configuracao', configuracao_monitor(
                    analisar=False, monitor_automatico=False, acao=False, repassar_historico=False,
                    repassar_checkins=False, pielot=False, sobrecarga=False,
                ))
                self.assertEqual(status, 200)
            return atores.responder(prompt, dados, esquema)

        with servidor(analista=AgenteAnalista(responder), acao=atores.propor) as post:
            post('/local/configuracao', configuracao_monitor())
            _, retorno = post(ROTA, pedido_foco())
            self.assertEqual(atores.etapas, ['analista', 'acao', 'revisao'])
            self.assertEqual(retorno['reason_code'], 'recusada')
            self.assertEqual(retorno['suggestions'], [])

    def test_pielot_real_nos_dois_gatilhos(self):
        fuso = 'America/Sao_Paulo'
        casos = [
            ((None, 165, None, 110, 75, 105, 0), True, 'estimativa'),
            ((90, 165, None, 110, 75, 105, None), True, 'sem_dados'),
            ((None, None, None, 110, 75, 105, 140), True, 'sem_dados'),
            ((None, 165, None, 110, 75, 105, 0), False, 'nao_autorizada'),
            (None, True, 'indisponivel'),
        ]
        for rota in (ROTA, ROTA_MONITOR):
            for totais, autorizado, esperado in casos:
                with self.subTest(rota=rota, esperado=esperado, totais=totais):
                    atores = AgentesDeTeste('sem_indicacao')
                    pedido = (pedido_foco(fuso=fuso) if rota == ROTA else pedido_monitor(
                        fuso=fuso, segundos=900, modo_teste=False,
                    ))
                    data = datetime.fromisoformat(pedido['observado_ate']).astimezone(ZoneInfo(fuso)).date()
                    dias = [(data - timedelta(days=i)).isoformat() for i in range(7, 0, -1)]
                    pedido['pielot_android'] = {'status': 'indisponivel'} if totais is None else {
                        'historico': [
                            {'data': dia, 'uso_total_minutos': total} for dia, total in zip(dias, totais)
                        ],
                    }
                    with servidor(analista=AgenteAnalista(atores.responder), acao=atores.propor) as post:
                        self.assertEqual(post('/local/configuracao', configuracao_monitor(pielot=autorizado))[0], 200)
                        codigo, retorno = post(rota, pedido)
                        self.assertEqual(codigo, 200, retorno)
                        self.assertEqual(retorno['sinais']['pielot'], esperado)
                        self.assertFalse(retorno['redes_simuladas'])
                        self.assertEqual(atores.etapas, ['analista'])
