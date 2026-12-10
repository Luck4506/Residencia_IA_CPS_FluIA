"""Prévia isolada. Os eventos do teste HTTP e as respostas dos agentes são fictícios."""

import argparse
import json
from datetime import date, datetime, timedelta, timezone
from pathlib import Path
from tempfile import TemporaryDirectory
from time import sleep
from unittest import TestCase
from uuid import uuid4

from agente_analista.agente import AgenteAnalista, Avaliacao, Sintese

from agente_analista.perfil.cadastro import BasePerfisLocal
from .monitor import PedidoMonitor, TentativasMonitor
from .service import Configuracao, analisar_monitor, configurar
from .server import criar_servidor
from .test_http import configuracao, servidor


ROTA = '/recommendations/local/monitor'


def insumos_sinteticos(*, suficientes=True):
    dados = {
        'pielot': {'historico': [
            {'data': (date(2026, 10, 22) + timedelta(days=i)).isoformat(), 'uso_total_minutos': total}
            for i, total in enumerate((155, 148, 183, 176, 195, 161, 174))
        ]},
        'sobrecarga': {
            'sono_horas': 6, 'divida_sono_3d': 1.5, 'estresse': 3, 'humor': 3,
            'tempo_distracao_min': 97, 'ratio_distracao': 0.56, 'media_sessao_min': 7,
            'taxa_fragmentacao_h': 6, 'uso_noturno_min': 24, 'maior_pausa_min': 30,
            'janela_foco_ativa': 0,
        },
    }

    if not suficientes:
        dados['pielot']['historico'][-1]['uso_total_minutos'] = None
        del dados['sobrecarga']['humor']
    return dados


def configuracao_monitor(**mudancas):
    return {**configuracao(pacote=None, estudo=False, monitor_automatico=True), **mudancas}


def pedido_monitor(*, segundos=30, fim=None, **mudancas):
    fim = fim or datetime.now(timezone.utc) - timedelta(seconds=2)
    apps = mudancas.pop('apps', [{'pacote': 'com.fluia.exemplo', 'primeiro_plano_ms': 600, 'maior_continuo_ms': 600}])
    return {
        'requestId': str(uuid4()), 'consentimento_envio': True, 'modo_teste': True, 'fuso': 'UTC',
        'apps': [{'trechos_observados': 1, 'em_curso_no_fim': index == 0, **app} for index, app in enumerate(apps)],
        'cobertura': 'desconhecida', 'fonte': 'SIMULATED', 'precisao': 'android_events_estimated',
        'observado_de': (fim - timedelta(seconds=segundos)).isoformat(), 'observado_ate': fim.isoformat(),
        **mudancas,
    }


class AgentesDeTeste:
    """Usa o Analista e o revisor reais com respostas e recorte de teste explícitos."""

    def __init__(self, resposta='aceite', *, imprimir=False, atraso_revisao=0):
        self.resposta = resposta
        self.imprimir = imprimir
        self.atraso_revisao = atraso_revisao
        self.etapas = []
        self.sintese_recebida = None
        self.acao_recebida = None

    def responder(self, _prompt, dados, esquema):
        if esquema is Sintese:
            self.etapas.append('analista')
            self.sintese_recebida = dados
            if self.imprimir:
                print('TESTE: Analista recebeu uma observação', flush=True)
            return Sintese(
                sintese=dados['frase_do_evento'], ids_ctbia=[],
                avaliacao_uso='sem_indicacao' if self.resposta == 'sem_indicacao' else 'merece_atencao',
            )
        assert esquema is Avaliacao
        self.etapas.append('revisao')
        if self.imprimir:
            print('TESTE: revisão iniciada', flush=True)
        if self.atraso_revisao:
            sleep(self.atraso_revisao)
        assert list(dados['evidencias_recuperadas']) == ['FIXTURE-MONITOR']
        return Avaliacao(
            pertinente=True, fundamentada=self.resposta == 'aceite', respeita_perfil=True,
            justificativa='Resposta simulada exclusivamente para verificar o transporte e o desfecho.',
        )

    def propor(self, entrada):
        self.acao_recebida = entrada
        self.etapas.append('acao')
        prova = {
            'id': 'FIXTURE-MONITOR',
            'texto': 'Exemplo fictício. A pessoa pode escolher uma pausa e manter comunicações importantes acessíveis.',
        }
        return {'orientacao': {
            'estrategia': 'Pausa opcional',
            'texto': 'Cenário de teste. Se quiser, faça uma pausa mantendo acessíveis as comunicações importantes.',
            'referencia': prova['id'], 'ferramenta': None,
        }}, [prova], ''


class MonitorHTTPTest(TestCase):
    def abrir(self, agentes, **opcoes):
        return servidor(
            analista=AgenteAnalista(agentes.responder), acao=agentes.propor, teste_monitor=True, **opcoes,
        )

    def test_aceite_sem_meta_com_redes_reais_e_deduplicacao(self):
        agentes = AgentesDeTeste()
        with self.abrir(agentes, dados_redes_teste=insumos_sinteticos()) as post:
            self.assertEqual(post('/local/configuracao', configuracao_monitor())[0], 200)
            codigo, resultado = post(ROTA, pedido_monitor(apps=[
                {'pacote': 'com.fluia.exemplo', 'primeiro_plano_ms': 600, 'maior_continuo_ms': 600},
                {'pacote': 'com.fluia.secundario', 'primeiro_plano_ms': 100, 'maior_continuo_ms': 100},
            ]))
            self.assertEqual(codigo, 200)
            self.assertTrue(resultado['simulado'])
            self.assertTrue(resultado['teste_monitor'])
            self.assertTrue(resultado['redes_simuladas'])
            self.assertEqual(resultado['status'], 'ok')
            self.assertEqual(resultado['sinais'], {'pielot': 'estimativa', 'sobrecarga': 'estimativa'})
            self.assertEqual(resultado['busca_analista'], 'hibrida')
            self.assertEqual(agentes.sintese_recebida['perfil']['metas'], [])
            self.assertNotIn('resumo_dias_anteriores', agentes.sintese_recebida)
            self.assertEqual(agentes.etapas, ['analista', 'acao', 'revisao'])
            self.assertNotIn('com.fluia.secundario', json.dumps(agentes.acao_recebida))
            self.assertEqual(post(ROTA, pedido_monitor())[1]['reason_code'], 'alerta_ja_registrado')
            self.assertEqual(agentes.etapas, ['analista', 'acao', 'revisao'])
            _, estado = post('/local/estado', {'fuso': 'UTC'})
            registro, = estado['historico']
            self.assertEqual(registro['revisao'], 'aceita')
            self.assertEqual(registro['adesao'], 'nao_verificado')

    def test_meta_e_contexto_e_nao_bloqueia_parecer_abaixo_do_limite(self):
        atores = AgentesDeTeste()
        with self.abrir(atores) as post:
            post('/local/configuracao', configuracao_monitor(pacote='com.fluia.exemplo', limite=60))
            _, resultado = post(ROTA, pedido_monitor())
            self.assertEqual(resultado['status'], 'ok')
            meta, = atores.sintese_recebida['perfil']['metas']
            self.assertEqual(meta['limite_diario_minutos'], 60)
            self.assertEqual(atores.etapas, ['analista', 'acao', 'revisao'])

    def test_tarde_prolongada_e_madrugada_usam_mesmo_contrato(self):
        for hora in (2, 16):
            with self.subTest(hora=hora):
                fim = datetime(2026, 12, 9, hora, 15, tzinfo=timezone.utc)
                pedido = PedidoMonitor.model_validate(pedido_monitor(
                    fim=fim, segundos=900, modo_teste=False, fonte='ANDROID_USAGE_EVENTS',
                    apps=[{'pacote': 'com.fluia.exemplo', 'primeiro_plano_ms': 840_000,
                           'maior_continuo_ms': 1_000_000}],
                ))
                entrada = pedido.para_ocorrencia(str(uuid4()), fim, minutos=15, teste=False, simulado=False)
                self.assertEqual(entrada.alerta.horario_alerta.hour, hora)
                self.assertEqual(entrada.relatorio_uso['precision'], 'android_events_estimated')
                self.assertEqual(entrada.relatorio_uso['apps'][0]['longestContinuousMs'], 1_000_000)

    def test_sem_insumos_continua_e_revisao_recusada_nao_tem_card(self):
        agentes = AgentesDeTeste('recusa')
        with self.abrir(agentes, dados_redes_teste=insumos_sinteticos(suficientes=False)) as post:
            post('/local/configuracao', configuracao_monitor())
            _, resultado = post(ROTA, pedido_monitor())
            self.assertTrue(resultado['redes_simuladas'])
            self.assertEqual(resultado['sinais'], {'pielot': 'sem_dados', 'sobrecarga': 'sem_dados'})
            self.assertEqual(resultado['reason_code'], 'recusada')
            self.assertEqual(resultado['suggestions'], [])
            self.assertEqual(agentes.etapas, ['analista', 'acao', 'revisao'])

    def test_sem_sinal_ou_consentimento_nao_consulta_llm(self):
        agentes = AgentesDeTeste()
        with self.abrir(agentes) as post:
            post('/local/configuracao', configuracao_monitor(monitor_automatico=False))
            self.assertEqual(post(ROTA, pedido_monitor())[0], 403)
            post('/local/configuracao', configuracao_monitor())
            self.assertEqual(post(ROTA, pedido_monitor(consentimento_envio=False))[0], 403)
            self.assertEqual(post(ROTA, pedido_monitor(segundos=5))[0], 400)
            self.assertEqual(post(ROTA, pedido_monitor(apps=[]))[0], 400)
            self.assertEqual(post(ROTA, pedido_monitor(eventos=[]))[0], 400)
            self.assertEqual(agentes.etapas, [])

    def test_dias_anteriores_perfil_declarado_e_parecer_sem_intervencao(self):
        classroom, tiktok = 'com.exemplo.classroom', 'com.exemplo.tiktok'
        apps = [
            {'pacote': classroom, 'primeiro_plano_ms': 22_000, 'maior_continuo_ms': 38_000},
            {'pacote': tiktok, 'primeiro_plano_ms': 700, 'maior_continuo_ms': 700},
        ]
        with TemporaryDirectory(prefix='fluia-medicoes-') as tmp:
            base = BasePerfisLocal(Path(tmp) / 'perfis')
            perfil = str(uuid4())
            config = configuracao_monitor(
                historico_medicoes=True, repassar_historico=False,
                horario_habitual_dormir='23:10', aplicativos_estudo_declarados=[classroom],
            )
            configurar(base, perfil, Configuracao.model_validate(config))
            agora = datetime.now(timezone.utc)
            for dias in (31, 2, 1):
                instante = agora - timedelta(days=dias)
                anterior = PedidoMonitor.model_validate(pedido_monitor(fim=instante, apps=apps))
                entrada = anterior.para_ocorrencia(perfil, instante, minutos=15, teste=True, simulado=True)
                self.assertTrue(base.registrar_medicao(perfil, entrada))
                if dias < 30:
                    self.assertFalse(base.registrar_medicao(perfil, entrada))

            atores = AgentesDeTeste('sem_indicacao')
            atual = PedidoMonitor.model_validate(pedido_monitor(apps=apps))
            resposta = analisar_monitor(
                base, perfil, atual, tentativas=TentativasMonitor(), analista=AgenteAnalista(atores.responder),
                propor=atores.propor, teste_monitor=True, simulado=True,
            )
            self.assertEqual(resposta['reason_code'], 'parecer_sem_indicacao_para_acao')
            self.assertEqual(atores.etapas, ['analista'])
            contexto = atores.sintese_recebida
            self.assertEqual(contexto['perfil']['apps_declarados_para_estudo'], [classroom])
            self.assertEqual(contexto['perfil']['apps_declarados_para_trabalho'], [])
            self.assertEqual(contexto['perfil']['horario_habitual_dormir_declarado'], '23:10')
            dias = contexto['resumo_dias_anteriores']['dias']
            self.assertEqual(len(dias), 2)
            self.assertEqual(dias[-1]['apps'][classroom]['primeiro_plano_ms'], 22_000)
            acumulado = contexto['acumulado_estimado_ate_esta_janela']
            self.assertTrue(acumulado['inclui_a_janela_atual'])
            self.assertEqual(acumulado['apps'][classroom]['primeiro_plano_ms'], 22_000)
            cadastro = base.ler(perfil)
            self.assertEqual(len(cadastro.monitor.medicoes), 3)
            registro, = cadastro.monitor.eventos.values()
            self.assertEqual(registro.parecer, 'sem_indicacao')
            self.assertIsNone(registro.sugestao)
            self.assertIsNone(registro.execucao)
            self.assertEqual(registro.adesao, 'nao_verificado')
            configurar(base, perfil, Configuracao.model_validate({**config, 'historico_medicoes': False}))
            self.assertFalse(base.ler(perfil).monitor.medicoes)

    def test_silencio_bloqueia_antes_do_analista(self):
        agentes = AgentesDeTeste()
        now = datetime.now(timezone.utc)
        silencio = {
            'dias_da_semana': list(range(1, 8)), 'fuso': 'UTC',
            'inicio_local': (now - timedelta(minutes=5)).strftime('%H:%M'),
            'fim_local': (now + timedelta(minutes=5)).strftime('%H:%M'),
        }
        with self.abrir(agentes) as post:
            post('/local/configuracao', configuracao_monitor(silencio=silencio))
            _, resultado = post(ROTA, pedido_monitor())
            self.assertEqual(resultado['reason_code'], 'bloqueado_por_limitacao_do_usuario')
            self.assertEqual(resultado['suggestions'], [])
            self.assertEqual(agentes.etapas, [])

    def test_uso_comum_sem_indicacao_ou_acao_sem_autorizacao_nao_consulta_acao(self):
        for resposta, permissao in [('sem_indicacao', True), ('aceite', False)]:
            agentes = AgentesDeTeste(resposta)
            with self.abrir(agentes) as post:
                post('/local/configuracao', configuracao_monitor(
                    acao=permissao, repassar_checkins=False, repassar_historico=False,
                    pielot=False, sobrecarga=False,
                ))
                _, resultado = post(ROTA, pedido_monitor())
                self.assertEqual(resultado['sinais'], {'pielot': 'nao_autorizada', 'sobrecarga': 'nao_autorizada'})
                self.assertEqual(resultado['suggestions'], [])
                self.assertEqual(agentes.etapas, ['analista'])


def main():
    parser = argparse.ArgumentParser(description='Ponte de teste do monitor com respostas fictícias.')
    parser.add_argument('--estado', type=Path, required=True)
    parser.add_argument('--resposta', choices=('aceite', 'recusa', 'sem_indicacao'), default='aceite')
    parser.add_argument('--redes', choices=('suficientes', 'insuficientes', 'reais'), default='insuficientes',
                        help='Entradas fictícias das redes; a coleta Android da prévia continua real.')
    parser.add_argument('--atraso-revisao', type=int, choices=range(31), default=0, metavar='SEGUNDOS')
    args = parser.parse_args()
    # A prévia usa um diretório novo e porta própria. Nenhuma opção roda no servidor normal.
    if args.estado.exists() or Path(__file__).resolve().parents[1] in args.estado.resolve().parents:
        parser.error('Indique um diretório novo e privado fora do repositório.')
    atores = AgentesDeTeste(args.resposta, imprimir=True, atraso_revisao=args.atraso_revisao)
    with criar_servidor(
        args.estado, porta=18766, analista=AgenteAnalista(atores.responder),
        propor=atores.propor, teste_monitor=True,
        dados_redes_teste=insumos_sinteticos(suficientes=args.redes == 'suficientes') if args.redes != 'reais' else None,
    ) as server:
        print('TESTE: coleta do emulador, respostas fictícias · 127.0.0.1:18766', flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass


if __name__ == '__main__':
    main()
