"""Chamadas estruturadas ao mesmo Ollama local usado pelo FluIA."""

from copy import deepcopy
import json
import os
import re
from typing import TypeVar

from httpx import HTTPError
from ollama import Client, ResponseError
from pydantic import BaseModel, ValidationError

from agente_analista.rag.base import prefixo_cientifico


OLLAMA_LOCAL = 'http://127.0.0.1:11434'
Resposta = TypeVar('Resposta', bound=BaseModel)


class FalhaOllama(RuntimeError):
    """O serviço ou a resposta da LLM está indisponível."""


def endereco_ollama_local() -> str:
    if os.environ.get('FLUIA_OLLAMA_CENARIOS') == 'validacao':
        return 'http://127.0.0.1:21435'
    if os.environ.get('FLUIA_OLLAMA_CENARIOS') == '1':
        return 'http://127.0.0.1:21434'
    return OLLAMA_LOCAL


def formato_resposta(esquema: type[BaseModel], dados: dict) -> dict:
    """Restringe os IDs de citação às evidências recuperadas nesta consulta."""
    formato = esquema.model_json_schema()
    campos = formato['properties']
    if 'referencia' in campos and 'trechos' in dados:
        ids = [trecho['id'] for trecho in dados['trechos']]
        alternativas = [{'type': 'null'}]
        if ids:
            alternativas.insert(0, {'type': 'string', 'enum': ids})
        campos['referencia'] = {
            'anyOf': alternativas,
            'description': 'Um único identificador de trecho ou nulo se não houver suporte.',
        }
    if 'ids_ctbia' in campos and 'ctbia' in dados:
        # Medidas e datas ficam no diagnóstico em Python, com o escopo original.
        campos['sintese']['pattern'] = r"^[A-Za-zÀ-ÖØ-öø-ÿ ,.'’–-]+$"
        campos['sintese']['description'] = 'Uma frase qualitativa sobre a meta aplicável ao evento.'
        trechos = dados['ctbia']['trechos']
        ids = [trecho['id'] for trecho in trechos]
        campos['ids_ctbia']['maxItems'] = len(ids)
        if ids:
            campos['ids_ctbia']['items']['enum'] = ids
        if 'frase_do_evento' in dados:
            # A observação pessoal vem do cadastro e do monitor.
            factual = deepcopy(formato)
            factual['properties']['sintese'] = {'type': 'string', 'enum': [dados['frase_do_evento']]}
            factual['properties']['ids_ctbia']['maxItems'] = 0
            if not ids:
                return factual
            prefixos = '|'.join(sorted({prefixo_cientifico(trecho) for trecho in trechos}))
            campos['sintese']['pattern'] = rf"^(?:{prefixos})[A-Za-zÀ-ÖØ-öø-ÿ ,.'’–-]+$"
            campos['ids_ctbia']['minItems'] = 1
            return {'anyOf': [factual, formato]}
    return formato


def conferir_pesos_locais(cliente: Client, modelo: str) -> None:
    # O servidor em loopback também admite modelos de nuvem e aliases.
    # A primeira instrução FROM do Modelfile local aponta para um blob dos pesos.
    detalhes = cliente.show(modelo)
    instrucoes = (linha.strip() for linha in (detalhes.modelfile or '').splitlines())
    origem = next((linha for linha in instrucoes if linha and not linha.startswith('#')), '')
    if not re.fullmatch(r'FROM .+[/\\]sha256-[0-9a-f]{64}', origem):
        raise FalhaOllama('Escolha um modelo Ollama com pesos instalados localmente.')


def responder_ollama(prompt: str, dados: dict, esquema: type[Resposta]) -> Resposta:
    modelo = os.getenv('OLLAMA_MODEL') or 'qwen2.5:3b'
    host = endereco_ollama_local()
    formato = formato_resposta(esquema, dados)
    # O system prompt define a tarefa. A mensagem do usuário carrega os dados da rodada.
    mensagens = [
        {
            'role': 'system',
            'content': f'{prompt}\nFormato JSON: {json.dumps(formato, ensure_ascii=False)}',
        },
        {'role': 'user', 'content': json.dumps(dados, ensure_ascii=False)},
    ]

    try:
        with Client(host=host, timeout=180, trust_env=False) as cliente:
            conferir_pesos_locais(cliente, modelo)
            resposta = cliente.chat(
                model=modelo,
                messages=mensagens,
                format=formato,
                stream=False,
                options={'temperature': 0, 'num_ctx': 8192, 'num_predict': 384},
            )
    except ResponseError as erro:
        if erro.status_code == 404:
            raise FalhaOllama(f'O Ollama não encontrou o modelo {modelo}. Confira ollama list.') from erro
        raise FalhaOllama(f'O Ollama devolveu um erro HTTP ({erro.status_code}).') from erro
    except (ConnectionError, HTTPError, OSError) as erro:
        raise FalhaOllama(f'Não foi possível acessar o Ollama local em {host}.') from erro
    except ValueError as erro:
        raise FalhaOllama('O Ollama devolveu uma resposta inválida.') from erro

    try:
        # Valida o JSON recebido antes de usá-lo no diagnóstico ou na revisão.
        return esquema.model_validate_json(resposta.message.content or '')
    except ValidationError as erro:
        raise FalhaOllama('A resposta do modelo não segue o formato esperado.') from erro
