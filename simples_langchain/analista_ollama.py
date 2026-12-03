"""Chamadas estruturadas ao mesmo Ollama local usado pelo FluIA."""

import json
import os
from typing import TypeVar

from httpx import HTTPError
from ollama import Client, ResponseError
from pydantic import BaseModel, ValidationError


Resposta = TypeVar('Resposta', bound=BaseModel)


class FalhaOllama(RuntimeError):
    """O serviço ou a resposta da LLM está indisponível."""


def responder_ollama(prompt: str, dados: dict, esquema: type[Resposta]) -> Resposta:
    modelo = os.getenv('OLLAMA_MODEL') or 'qwen2.5:3b'
    formato = esquema.model_json_schema()
    # O system prompt define a tarefa. A mensagem do usuário carrega os dados da rodada.
    mensagens = [
        {
            'role': 'system',
            'content': f'{prompt}\nFormato JSON: {json.dumps(formato, ensure_ascii=False)}',
        },
        {'role': 'user', 'content': json.dumps(dados, ensure_ascii=False)},
    ]

    try:
        with Client(host='http://127.0.0.1:11434', timeout=180, trust_env=False) as cliente:
            resposta = cliente.chat(
                model=modelo,
                messages=mensagens,
                format=formato,
                stream=False,
                options={'temperature': 0, 'num_ctx': 8192},
            )
    except ResponseError as erro:
        if erro.status_code == 404:
            raise FalhaOllama(f'O Ollama não encontrou o modelo {modelo}. Confira ollama list.') from erro
        raise FalhaOllama(f'O Ollama devolveu um erro HTTP ({erro.status_code}).') from erro
    except (ConnectionError, HTTPError, OSError) as erro:
        raise FalhaOllama('Não foi possível acessar o Ollama local em 127.0.0.1:11434.') from erro
    except ValueError as erro:
        raise FalhaOllama('O Ollama devolveu uma resposta inválida.') from erro

    try:
        # Valida o JSON recebido antes de usá-lo no diagnóstico ou na revisão.
        return esquema.model_validate_json(resposta.message.content or '')
    except ValidationError as erro:
        raise FalhaOllama('A resposta do modelo não segue o formato esperado.') from erro
