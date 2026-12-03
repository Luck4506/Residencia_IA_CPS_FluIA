"""Modelo dos perfis compartilhados e fonte fictícia para desenvolvimento."""

import json
from pathlib import Path
from typing import Annotated, Literal, Protocol

from pydantic import BaseModel, ConfigDict, Field

from contratos_analista import Texto


class MetaUso(BaseModel):
    model_config = ConfigDict(extra='forbid', strict=True)

    descricao: Texto
    limite_diario_minutos: Annotated[int, Field(ge=0, le=1440)] | None = None
    aplicativos: list[Texto] = Field(default_factory=list)
    contexto: Literal['estudo'] | None = None


class PerfilUsuario(BaseModel):
    model_config = ConfigDict(extra='forbid', strict=True)

    usuario_id: Texto
    metas: list[MetaUso] = Field(default_factory=list)
    habitos_uso: list[Texto] = Field(default_factory=list)
    preferencias: list[Texto] = Field(default_factory=list)
    aplicativos_de_trabalho: list[Texto] = Field(default_factory=list)


def limite_diario_unico(perfil: dict, pacote: str | None) -> int | None:
    """Devolve a meta em minutos se as metas diárias do aplicativo concordarem."""
    limites = {
        meta['limite_diario_minutos']
        for meta in perfil.get('metas', [])
        if pacote in meta['aplicativos'] and meta['limite_diario_minutos'] is not None
    }
    if len(limites) == 1:
        return limites.pop()
    return None


class ConsultaPerfis(Protocol):
    def consultar(self, usuario_id: str) -> PerfilUsuario | None:
        """Retorna o perfil, ou None quando o usuário ainda não tem cadastro."""


class BasePerfisMock:
    def __init__(self, arquivo: Path, modelo: type[PerfilUsuario] = PerfilUsuario):
        self.arquivo = arquivo
        self.modelo = modelo

    def consultar(self, usuario_id: str) -> PerfilUsuario | None:
        perfis = json.loads(self.arquivo.read_text(encoding='utf-8'))

        if not isinstance(perfis, dict):
            raise ValueError('A base precisa ser um objeto indexado por usuário.')

        if usuario_id not in perfis:
            return None

        return self.modelo.model_validate(perfis[usuario_id])


PERFIS_MOCK = BasePerfisMock(Path(__file__).with_name('dados_analista') / 'perfis.json')
