"""A projeção de sobrecarga usa somente insumos compatíveis do cadastro."""

from datetime import datetime, timedelta, timezone
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest import TestCase
from uuid import uuid4

from agente_analista.perfil.cadastro import BasePerfisLocal
from agente_analista.perfil.checkins import RespostasCheckin
from agente_analista.sinais.ferramentas import prever_sobrecarga

from .monitor import PedidoMonitor
from .service import Configuracao, configurar
from .signals import preparar_sinais
from .test_monitor import configuracao_monitor, pedido_monitor


class SinaisMonitorTest(TestCase):
    def test_cenario_projeca_checkin_autorizado_e_alinhado_sem_preencher_lacunas(self):
        with TemporaryDirectory() as pasta:
            perfil_id = str(uuid4())
            observado = datetime(2026, 12, 10, 4, tzinfo=timezone.utc)
            instante_registro = observado - timedelta(hours=1)
            base = BasePerfisLocal(Path(pasta) / 'perfis', agora=lambda: instante_registro)
            config = Configuracao.model_validate(configuracao_monitor())
            configurar(base, perfil_id, config)
            respostas = RespostasCheckin(sono_horas=6.5, estresse=4, humor=2)
            base.registrar_checkin(perfil_id, 'UTC', respostas)
            pedido = PedidoMonitor.model_validate(
                pedido_monitor(segundos=900, fim=observado, modo_teste=False),
            )
            entrada = pedido.para_ocorrencia(perfil_id, observado, minutos=15, teste=False, simulado=True)

            def insumos():
                return preparar_sinais(base.ler(perfil_id), entrada, None, exigir_personalizacao=True)

            projetado = insumos()
            self.assertEqual(projetado['sobrecarga'], {
                'sono_horas': 6.5, 'estresse': 4, 'humor': 2, 'janela_foco_ativa': 0,
            })
            self.assertEqual(prever_sobrecarga(projetado)['status'], 'sem_dados')

            # Somente este teste do artefato fornece as sete medições ausentes.
            telemetria_de_instrumentacao = {
                'divida_sono_3d': 1.25, 'tempo_distracao_min': 60.0, 'ratio_distracao': 0.4,
                'media_sessao_min': 12.0, 'taxa_fragmentacao_h': 3.0,
                'uso_noturno_min': 25.0, 'maior_pausa_min': 55.0,
            }
            completo = {'sobrecarga': {**projetado['sobrecarga'], **telemetria_de_instrumentacao}}
            self.assertEqual(prever_sobrecarga(completo)['status'], 'estimativa')

            configurar(base, perfil_id, config.model_copy(update={'personalizar': False, 'repassar_checkins': False}))
            self.assertEqual(insumos()['sobrecarga'], {'janela_foco_ativa': 0})
            self.assertTrue(base.ler(perfil_id).checkins)

            configurar(base, perfil_id, config)
            instante_registro = observado + timedelta(hours=1)
            base.registrar_checkin(perfil_id, 'UTC', respostas)
            self.assertEqual(insumos()['sobrecarga'], {'janela_foco_ativa': 0})

            configurar(base, perfil_id, config.model_copy(update={'sobrecarga': False}))
            self.assertNotIn('sobrecarga', insumos())
