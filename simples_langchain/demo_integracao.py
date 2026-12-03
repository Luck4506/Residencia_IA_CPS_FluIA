"""Fluxo do monitor Android, do Agente Analista e do Agente de Ação no terminal."""

import argparse
from collections.abc import Callable
from contextlib import redirect_stdout
from datetime import datetime, timezone
import json
from os.path import expanduser
from pathlib import Path
import sys
from zoneinfo import ZoneInfo

from pydantic import TypeAdapter

from contratos_analista import Horario
from integracao_android import EntradaMonitor, PerfilIntegracao, analisar_entrada, limitacao_vigente
from perfis_analista import BasePerfisMock, ConsultaPerfis
from ponte_acao import montar_entrada_acao, propor_com_rag
from prototipo_analista import AgenteAnalista, DADOS


PERFIS_INTEGRACAO = BasePerfisMock(DADOS / 'perfis_integracao.json', PerfilIntegracao)
MOCK = DADOS / 'monitor_tiktok.json'
HORA_MOCK = '2026-10-29T18:05:00-03:00'
CASOS_MENU = {
    '1': ('TikTok · fora do expediente', MOCK, HORA_MOCK),
    '2': ('TikTok · horário de silêncio', MOCK, '2026-10-29T16:00:00-03:00'),
    '3': ('Instagram · durante o estudo', DADOS / 'monitor_instagram.json', '2026-10-29T15:05:00-03:00'),
    '4': ('WhatsApp · uso profissional', DADOS / 'monitor_whatsapp.json', '2026-10-29T10:05:00-03:00'),
}


def executar_fluxo(
    entrada: EntradaMonitor,
    *,
    agora: Callable[[], datetime],
    analista: AgenteAnalista,
    propor: Callable[[dict], tuple[dict | None, list[dict], str]] = propor_com_rag,
    perfis: ConsultaPerfis = PERFIS_INTEGRACAO,
) -> dict:
    resultado_analise = analisar_entrada(entrada, perfis)
    if resultado_analise['status'] == 'rejeitado':
        return resultado_analise

    analise = resultado_analise['analise']
    uso = analise['contexto']['uso_android']
    diagnostico = analista.completar_diagnostico(resultado_analise)['diagnostico']
    instante = agora()
    regra = limitacao_vigente(analise, instante)
    diagnostico_id = f'diag_{entrada.alerta_id}'
    resultado = {
        'diagnostico_id': diagnostico_id,
        'alerta_id': entrada.alerta_id,
        'gerado_em': instante.isoformat(),
        'simulado': entrada.relatorio_uso.get('source') == 'SIMULATED',
        'uso_android': {campo: uso[campo] for campo in ('status', 'origem', 'precisao') if campo in uso},
        'diagnostico': diagnostico,
    }

    # Só consulta a Ação quando o diagnóstico confirma o caso e o perfil permite.
    if diagnostico['status'] != 'confirmado':
        diagnostico['encaminhamento'] = 'encerrar_sem_proposta'
        return resultado
    if regra:
        diagnostico.update(
            encaminhamento='bloqueado_por_limitacao_do_usuario',
            motivo_encaminhamento=regra.descricao,
            limitacao_id=regra.id,
        )
        return resultado
    if diagnostico['llm']['status'] != 'ok':
        diagnostico['encaminhamento'] = 'falha_na_sintese'
        return resultado

    hora_local = instante.astimezone(ZoneInfo(entrada.fuso))
    entrada_acao = montar_entrada_acao(
        analise, diagnostico_id, diagnostico['texto'], avaliado_em=hora_local.isoformat(),
    )
    diagnostico['encaminhamento'] = 'avaliar_proposta'
    try:
        proposta, chunks, justificativa = propor(entrada_acao)
    except Exception as erro:
        resultado['erro_acao'] = f'{type(erro).__name__}: {erro}'
        return resultado

    ids_chunks = [chunk['id'] for chunk in chunks]
    if proposta is None:
        resultado['sem_acao'] = {'justificativa': justificativa, 'chunks_recuperados': ids_chunks}
        return resultado

    resultado['proposta'] = {'diagnostico_id': diagnostico_id, **proposta, 'chunks_recuperados': ids_chunks}
    # O horário de silêncio pode ter começado enquanto a Ação montava a proposta.
    regra = limitacao_vigente(analise, agora())
    if regra:
        resultado['avaliacao'] = {
            'decisao': 'recusada',
            'codigo': 'bloqueado_por_limitacao_do_usuario',
            'justificativa': regra.descricao,
            'limitacao_id': regra.id,
        }
    else:
        resultado['avaliacao'] = analista.avaliar_analise(resultado_analise, proposta, chunks_acao=chunks)

    resultado['avaliacao']['diagnostico_id'] = diagnostico_id
    return resultado


def exibir(resultado: dict) -> None:
    diagnostico = resultado['diagnostico']
    print(f"\n[1/3] Analista · {resultado['diagnostico_id']}")
    print(diagnostico['texto'])
    print(f"\nEncaminhamento · {diagnostico['encaminhamento']}")
    if 'motivo_encaminhamento' in diagnostico:
        print(diagnostico['motivo_encaminhamento'])
    if 'erro_acao' in resultado:
        print(f"\n[2/3] Ação · {resultado['erro_acao']}")
    if 'sem_acao' in resultado:
        print('\n[2/3] Ação · sem proposta de intervenção')
        print(resultado['sem_acao']['justificativa'])
    if 'proposta' in resultado:
        proposta = resultado['proposta']
        print(f"\n[2/3] Ação · trechos recuperados {', '.join(proposta['chunks_recuperados'])}")
        print(json.dumps(proposta['metodo_acao'], ensure_ascii=False, indent=2))
        print(proposta['justificativa']['motivo'])
        avaliacao = resultado['avaliacao']
        print(f"\n[3/3] Analista · proposta {avaliacao['decisao']}")
        print(avaliacao['justificativa'])


def executar_arquivo(caminho: Path, instante_mock: datetime | None, *, emitir_json: bool = False) -> int:
    entrada = EntradaMonitor.model_validate_json(caminho.read_text(encoding='utf-8'))

    def agora() -> datetime:
        return instante_mock or datetime.now(timezone.utc)

    with redirect_stdout(sys.stderr):
        resultado = executar_fluxo(entrada, agora=agora, analista=AgenteAnalista())
    if emitir_json or resultado.get('status') == 'rejeitado':
        print(json.dumps(resultado, ensure_ascii=False, indent=2))
    else:
        exibir(resultado)
    return int(
        resultado.get('status') == 'rejeitado'
        or 'erro_acao' in resultado
        or resultado['diagnostico']['llm']['status'] == 'erro'
        or resultado.get('avaliacao', {}).get('codigo') == 'ollama_indisponivel'
    )


def executar_menu() -> int:
    while True:
        print('\nFluIA · escolha um cenário')
        for numero, (nome, _, _) in CASOS_MENU.items():
            print(f'  {numero}  {nome}')
        print('  5  Abrir outro JSON do monitor\n  0  Sair')
        try:
            opcao = input('Opção: ').strip()
            if opcao == '0':
                return 0
            if opcao == '5':
                arquivo = input('Caminho do JSON: ').strip().strip('\'"').strip()
                if not arquivo:
                    print('Informe o caminho de um arquivo JSON.')
                    continue
                caminho, instante = Path(expanduser(arquivo)), None
            elif opcao in CASOS_MENU:
                _, caminho, horario = CASOS_MENU[opcao]
                instante = datetime.fromisoformat(horario)
            else:
                print('Escolha uma das opções exibidas.')
                continue
        except (EOFError, KeyboardInterrupt):
            print()
            return 0

        print(f'\nJSON selecionado · {caminho}')
        try:
            executar_arquivo(caminho, instante)
        except (OSError, ValueError) as erro:
            print(f'Não foi possível processar o JSON.\n{erro}')
        except KeyboardInterrupt:
            print('\nExecução interrompida.')


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    entrada = parser.add_mutually_exclusive_group()
    entrada.add_argument('--entrada', type=Path, help='JSON do monitor. O padrão lê o mock do TikTok.')
    entrada.add_argument('--menu', action='store_true', help='Escolhe e repete casos no mesmo terminal.')
    parser.add_argument('--em', help='Horário ISO 8601 com fuso reservado ao mock do TikTok.')
    parser.add_argument('--json', action='store_true', help='Imprime as etapas em um objeto JSON.')
    args = parser.parse_args()
    if args.menu:
        if args.em or args.json:
            parser.error('--menu não pode ser combinado com --em ou --json.')
        return executar_menu()
    if args.entrada and args.em:
        parser.error('--em só está disponível para o mock integrado.')
    try:
        instante = None if args.entrada else TypeAdapter(Horario).validate_python(args.em or HORA_MOCK)
        return executar_arquivo(args.entrada or MOCK, instante, emitir_json=args.json)
    except (OSError, ValueError) as erro:
        parser.error(str(erro))


if __name__ == '__main__':
    raise SystemExit(main())
