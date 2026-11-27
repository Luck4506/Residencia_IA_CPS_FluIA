"""Fluxo do monitor Android, do Agente Analista e do Agente de Ação no terminal."""

import argparse
from collections.abc import Callable
from contextlib import redirect_stdout
from datetime import datetime, timezone
import json
from pathlib import Path
import sys
from zoneinfo import ZoneInfo

from pydantic import TypeAdapter, ValidationError

from contratos_analista import Horario
from integracao_android import EntradaMonitor, PerfilIntegracao, analisar_entrada, limitacao_vigente
from perfis_analista import BasePerfisMock, ConsultaPerfis
from ponte_acao import montar_entrada_acao, propor_com_rag
from prototipo_analista import AgenteAnalista, DADOS


PERFIS_INTEGRACAO = BasePerfisMock(DADOS / 'perfis_integracao.json', PerfilIntegracao)
MOCK = DADOS / 'monitor_tiktok.json'
HORA_MOCK = '2026-10-29T18:05:00-03:00'


def executar_fluxo(
    entrada: EntradaMonitor,
    *,
    agora: Callable[[], datetime],
    analista: AgenteAnalista,
    propor: Callable[[dict], tuple[dict | None, list[dict], str]] = propor_com_rag,
    perfis: ConsultaPerfis = PERFIS_INTEGRACAO,
) -> dict:
    analise = analisar_entrada(entrada, perfis)
    if analise['status'] == 'rejeitado':
        return analise

    contexto = analise['analise']['contexto']
    uso = contexto['uso_android']
    diagnostico = analista.completar_diagnostico(analise)['diagnostico']
    instante = agora()
    regra = limitacao_vigente(analise['analise'], instante)
    diagnostico_id = f'diag_{entrada.alerta_id}'
    resultado = {
        'diagnostico_id': diagnostico_id,
        'alerta_id': entrada.alerta_id,
        'gerado_em': instante.isoformat(),
        'simulado': entrada.relatorio_uso.get('source') == 'SIMULATED',
        'uso_android': {campo: uso[campo] for campo in ('status', 'origem', 'precisao') if campo in uso},
        'diagnostico': diagnostico,
    }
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
        analise['analise'], diagnostico_id, diagnostico['texto'], avaliado_em=hora_local.isoformat(),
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
    regra = limitacao_vigente(analise['analise'], agora())
    if regra:
        resultado['avaliacao'] = {
            'decisao': 'recusada',
            'codigo': 'bloqueado_por_limitacao_do_usuario',
            'justificativa': regra.descricao,
            'limitacao_id': regra.id,
        }
    else:
        resultado['avaliacao'] = analista.avaliar_analise(analise, proposta, chunks_acao=chunks)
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


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--entrada', type=Path, help='JSON do monitor. O padrão lê o mock do TikTok.')
    parser.add_argument('--em', help='Horário ISO 8601 com fuso reservado ao mock do TikTok.')
    parser.add_argument('--json', action='store_true', help='Imprime as etapas em um objeto JSON.')
    args = parser.parse_args()
    if args.entrada and args.em:
        parser.error('--em só está disponível para o mock integrado.')
    try:
        entrada = EntradaMonitor.model_validate_json((args.entrada or MOCK).read_text(encoding='utf-8'))
        instante_mock = None if args.entrada else TypeAdapter(Horario).validate_python(args.em or HORA_MOCK)
    except (OSError, ValidationError) as erro:
        parser.error(str(erro))

    def agora() -> datetime:
        return instante_mock or datetime.now(timezone.utc)

    with redirect_stdout(sys.stderr):
        resultado = executar_fluxo(entrada, agora=agora, analista=AgenteAnalista())
    if args.json or resultado.get('status') == 'rejeitado':
        print(json.dumps(resultado, ensure_ascii=False, indent=2))
    else:
        exibir(resultado)
    return int(
        resultado.get('status') == 'rejeitado'
        or 'erro_acao' in resultado
        or resultado['diagnostico']['llm']['status'] == 'erro'
        or resultado.get('avaliacao', {}).get('codigo') == 'ollama_indisponivel'
    )


if __name__ == '__main__':
    raise SystemExit(main())
