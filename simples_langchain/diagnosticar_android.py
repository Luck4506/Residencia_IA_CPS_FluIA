"""Gera um diagnóstico a partir do relatório JSON exportado pelo Android."""

import argparse
import json
from pathlib import Path
from typing import get_args
from zoneinfo import ZoneInfo

from analista import receber_alerta
from contratos_analista import PeriodoUso
from diagnostico import TipoEvento
from uso_android import IntervaloAndroid


class RelatorioImportado:
    def __init__(self, dados: dict):
        self.dados = dados

    def consultar(self, usuario_id: str, periodo: PeriodoUso) -> dict:
        # O fluxo do Analista confere o período e o usuário informado pelo relatório.
        return self.dados


def montar_alerta(args: argparse.Namespace, relatorio: dict) -> dict:
    intervalo = IntervaloAndroid.model_validate(relatorio['requestedPeriod'])
    inicio, fim = intervalo.start, intervalo.end

    # A exportação guarda a janela em UTC e o fuso em que o usuário a consultou.
    if 'timeZone' in relatorio:
        zona = ZoneInfo(relatorio['timeZone'])
        inicio, fim = inicio.astimezone(zona), fim.astimezone(zona)

    return {
        'usuario_id': args.usuario,
        'script_origem': 'importacao_android',
        'motivo': 'Avaliar o uso registrado no relatório Android.',
        'horario_alerta': relatorio['collectedAt'],
        'periodo_uso': {'inicio': inicio.isoformat(), 'fim': fim.isoformat()},
        'evento_aplicativo': {
            'tipo': args.tipo,
            'pacote': args.pacote,
            'aberturas': args.aberturas,
            'aberturas_apos_notificacao': args.apos_notificacao,
        },
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('relatorio', type=Path, help='Arquivo JSON exportado pelo Android')
    parser.add_argument('--usuario', required=True, help='Identificador do usuário no Analista')
    parser.add_argument('--pacote', required=True, help='Identificador Android do aplicativo')
    parser.add_argument('--tipo', choices=get_args(TipoEvento), default='limite_diario_app')
    parser.add_argument('--aberturas', type=int, help='Contagem registrada pelo script de alerta')
    parser.add_argument('--apos-notificacao', type=int, help='Aberturas próximas a notificações, registradas pelo script')
    args = parser.parse_args()

    try:
        relatorio = json.loads(args.relatorio.read_text(encoding='utf-8'))
        if not isinstance(relatorio, dict) or relatorio.get('status') != 'success':
            parser.error('Use um relatório de uso exportado após uma consulta bem-sucedida.')
        alerta = montar_alerta(args, relatorio)
    except (OSError, ValueError, TypeError, KeyError):
        parser.error('Confira o arquivo JSON, a janela de uso, o horário de coleta e o fuso do relatório.')

    resposta = receber_alerta(alerta, uso_android=RelatorioImportado(relatorio))
    if resposta['status'] == 'rejeitado':
        erros = [f"{erro['campo']} ({erro['mensagem']})" for erro in resposta['erros']]
        parser.error('Confira os dados do alerta. ' + ' '.join(erros))

    print(resposta['diagnostico']['texto'])


if __name__ == '__main__':
    main()
