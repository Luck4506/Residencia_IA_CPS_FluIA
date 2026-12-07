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


class ConsentimentosPerfil(BaseModel):
    model_config = ConfigDict(extra='forbid', strict=True)

    analisar_uso_android: bool = False
    prever_pielot: bool = False
    estimar_sobrecarga: bool = False
    consultar_acao: bool = False


class PerfilUsuario(BaseModel):
    model_config = ConfigDict(extra='forbid', strict=True)

    usuario_id: Texto
    metas: list[MetaUso] = Field(default_factory=list)
    habitos_uso: list[Texto] = Field(default_factory=list)
    preferencias: list[Texto] = Field(default_factory=list)
    aplicativos_de_trabalho: list[Texto] = Field(default_factory=list)
    consentimentos: ConsentimentosPerfil = Field(default_factory=ConsentimentosPerfil)


def metas_do_evento(perfil: dict, evento: dict) -> list[dict]:
    """Seleciona as metas pertinentes sem expor os demais aplicativos do perfil."""
    metas = perfil.get('metas', [])
    tipo = evento.get('tipo')
    pacote = evento.get('pacote')
    if tipo == 'limite_diario_app':
        return [meta for meta in metas if meta['contexto'] is None and pacote in meta['aplicativos']]
    if tipo == 'interrupcoes_estudo':
        return [
            meta for meta in metas
            if meta['contexto'] == 'estudo' and (not meta['aplicativos'] or pacote in meta['aplicativos'])
        ]
    if tipo == 'uso_profissional':
        return [meta for meta in metas if meta['contexto'] is None and not meta['aplicativos']]
    return [meta for meta in metas if not meta['aplicativos']]


def consentimento_ativo(consulta: dict, campo: str) -> bool:
    return consulta.get('dados', {}).get('consentimentos', {}).get(campo) is True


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

        perfil = self.modelo.model_validate(perfis[usuario_id])
        # Os cenários de demonstração simulam permissões explícitas.
        if 'consentimentos' not in perfil.model_fields_set:
            perfil.consentimentos = ConsentimentosPerfil(
                analisar_uso_android=True, prever_pielot=True, estimar_sobrecarga=True, consultar_acao=True,
            )
        return perfil


PERFIS_MOCK = BasePerfisMock(Path(__file__).with_name('dados_analista') / 'perfis.json')
