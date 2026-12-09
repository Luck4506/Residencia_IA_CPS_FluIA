"""Entrada do monitor que entrega ao Analista o relatório de uso do Android."""

from dataclasses import dataclass
from datetime import datetime, time, timedelta
from typing import Annotated, Literal
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from pydantic import BaseModel, ConfigDict, Field, StringConstraints, field_validator, model_validator

from agente_analista.alertas import AlertaUso, receber_alerta
from agente_analista.perfil.checkins import horario_no_fuso
from agente_analista.contratos import PeriodoUso, Texto
from agente_analista.perfil.contrato import ConsultaPerfis, PerfilUsuario


def conferir_fuso(valor: str) -> str:
    try:
        ZoneInfo(valor)
    except (ValueError, ZoneInfoNotFoundError) as erro:
        raise ValueError('Informe um fuso IANA válido, como America/Sao_Paulo.') from erro
    return valor


HoraLocal = Annotated[str, StringConstraints(pattern=r'^(?:[01][0-9]|2[0-3]):[0-5][0-9]$')]
DiaDaSemana = Annotated[int, Field(ge=1, le=7)]


class PeriodoSilencio(BaseModel):
    model_config = ConfigDict(strict=True, extra='forbid')

    contexto: Texto
    dias_da_semana: Annotated[list[DiaDaSemana], Field(min_length=1)]
    inicio_local: HoraLocal
    fim_local: HoraLocal
    fuso: Texto

    _validar_fuso = field_validator('fuso')(conferir_fuso)

    @model_validator(mode='after')
    def conferir_intervalo(self):
        if self.inicio_local == self.fim_local:
            raise ValueError('O início e o fim do horário de silêncio devem ser diferentes.')
        return self

    def vigente(self, instante: datetime) -> bool:
        local = instante.astimezone(ZoneInfo(self.fuso))
        dia = local.isoweekday()
        hora = local.time()
        inicio = time.fromisoformat(self.inicio_local)
        fim = time.fromisoformat(self.fim_local)

        if inicio < fim:
            return dia in self.dias_da_semana and inicio <= hora < fim

        # Em períodos noturnos, a parte depois da meia-noite pertence ao dia de início.
        if hora < fim:
            dia_anterior = (local.date() - timedelta(days=1)).isoweekday()
            return dia_anterior in self.dias_da_semana
        return dia in self.dias_da_semana and hora >= inicio


class LimitacaoSilencio(BaseModel):
    model_config = ConfigDict(strict=True, extra='forbid')

    id: Texto
    codigo: Literal['bloquear_notificacoes_fluia']
    descricao: Texto
    origem: Literal['perfil_usuario'] = 'perfil_usuario'
    periodo: PeriodoSilencio | None = None


class PerfilIntegracao(PerfilUsuario):
    limitacoes: list[LimitacaoSilencio] = Field(default_factory=list)


class EntradaMonitor(BaseModel):
    model_config = ConfigDict(strict=True, extra='forbid')

    alerta_id: Texto
    fuso: Texto
    alerta: AlertaUso
    relatorio_uso: dict
    dados_redes: dict[str, object] | None = None

    _validar_fuso = field_validator('fuso')(conferir_fuso)

    def dados_alerta(self) -> dict:
        dados = self.alerta.model_dump(mode='json', exclude_unset=True)
        fuso = ZoneInfo(self.fuso)
        periodo = self.alerta.periodo_uso
        dados['horario_alerta'] = horario_no_fuso(self.alerta.horario_alerta, fuso).isoformat()
        # O limite diário é avaliado no dia local informado pelo monitor.
        dados['periodo_uso'] = {
            'inicio': periodo.inicio.astimezone(fuso).isoformat(),
            'fim': periodo.fim.astimezone(fuso).isoformat(),
        }
        return dados


@dataclass(frozen=True)
class RelatorioDoMonitor:
    usuario_id: str
    periodo: PeriodoUso
    relatorio: dict

    def consultar(self, usuario_id: str, periodo: PeriodoUso) -> dict | None:
        if usuario_id != self.usuario_id:
            return {'status': 'access_denied'}
        return self.relatorio if periodo == self.periodo else None


def analisar_entrada(entrada: EntradaMonitor, perfis: ConsultaPerfis) -> dict:
    """Usa o relatório que veio com o alerta e consulta o perfil como fonte separada."""
    alerta = entrada.alerta
    fonte = RelatorioDoMonitor(alerta.usuario_id, alerta.periodo_uso, entrada.relatorio_uso)
    return receber_alerta(entrada.dados_alerta(), perfis=perfis, uso_android=fonte)


def limitacao_vigente(analise: dict, instante: datetime) -> LimitacaoSilencio | None:
    perfil = analise['contexto']['perfil'].get('dados', {})
    for regra in perfil.get('limitacoes', []):
        limitacao = LimitacaoSilencio.model_validate(regra)
        if limitacao.periodo is None or limitacao.periodo.vigente(instante):
            return limitacao
    return None
