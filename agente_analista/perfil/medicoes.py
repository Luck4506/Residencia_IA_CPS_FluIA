"""Agregados determinísticos de janelas autorizadas. Nenhum evento Android é retido."""

from datetime import date, datetime, timedelta
from typing import Annotated
from zoneinfo import ZoneInfo

from pydantic import AwareDatetime, BaseModel, BeforeValidator, ConfigDict, Field

from agente_analista.perfil.checkins import ler_timestamp


Instante = Annotated[AwareDatetime, BeforeValidator(ler_timestamp)]
MAX_DIAS_GUARDADOS = 64


class AppNoDia(BaseModel):
    model_config = ConfigDict(strict=True, extra='forbid')

    primeiro_plano_ms: int = 0
    maior_continuo_ms: int = 0
    horas_de_fim: list[int] = Field(default_factory=list, max_length=24)


class DiaMedido(BaseModel):
    model_config = ConfigDict(strict=True, extra='forbid')

    dia: str
    fuso: str
    origem: str
    primeiro_inicio: Instante
    ultimo_fim: Instante
    janelas: int = 0
    apps: dict[str, AppNoDia] = Field(default_factory=dict)

    def acumular(self, fim_local: datetime, apps: list[dict]) -> None:
        self.janelas += 1
        self.ultimo_fim = fim_local
        for item in apps:
            app = self.apps.setdefault(item['packageName'], AppNoDia())
            app.primeiro_plano_ms += item['foregroundTimeMs']
            app.maior_continuo_ms = max(app.maior_continuo_ms, item['longestContinuousMs'])
            app.horas_de_fim = sorted({*app.horas_de_fim, fim_local.hour})


def acumular_janela(dias: dict[str, DiaMedido], entrada) -> bool:
    periodo = entrada.alerta.periodo_uso
    fuso = entrada.fuso
    origem = entrada.relatorio_uso['source']
    if any(dia.origem == origem and periodo.inicio < dia.ultimo_fim for dia in dias.values()):
        return False
    fim_local = periodo.fim.astimezone(ZoneInfo(fuso))
    dia = fim_local.date().isoformat()
    chave = f'{dia}:{fuso}:{origem}'
    if chave not in dias:
        if len(dias) >= MAX_DIAS_GUARDADOS:
            mais_antigo = min(dias, key=lambda item: dias[item].ultimo_fim)
            del dias[mais_antigo]
        dias[chave] = DiaMedido(
            dia=dia, fuso=fuso, origem=origem, primeiro_inicio=periodo.inicio, ultimo_fim=fim_local,
        )
    dias[chave].acumular(fim_local, entrada.relatorio_uso['apps'])
    return True


def resumo_anteriores(dias: dict[str, DiaMedido], entrada) -> list[dict]:
    fim_local = entrada.alerta.periodo_uso.fim.astimezone(ZoneInfo(entrada.fuso))
    dia_atual = fim_local.date()
    inicio = dia_atual - timedelta(days=7)
    pacotes = {app['packageName'] for app in entrada.relatorio_uso['apps']}
    origem = entrada.relatorio_uso['source']
    relevantes = sorted(
        (dia for dia in dias.values() if dia.origem == origem and dia.fuso == entrada.fuso
         and inicio <= date.fromisoformat(dia.dia) < dia_atual),
        key=lambda item: item.dia,
    )
    return [
        {
            'dia': dia.dia, 'janelas_com_uso': dia.janelas,
            'apps': {pkg: dia.apps[pkg].model_dump() for pkg in sorted(pacotes & dia.apps.keys())},
        } for dia in relevantes
    ]


def resumo_para_analise(dias: dict[str, DiaMedido], entrada) -> dict:
    fim = entrada.alerta.periodo_uso.fim
    dia_local = fim.astimezone(ZoneInfo(entrada.fuso)).date().isoformat()
    origem = entrada.relatorio_uso['source']
    atual = dias.get(f"{dia_local}:{entrada.fuso}:{origem}")
    if atual is None or atual.ultimo_fim != fim:
        return {}
    pacotes = {app['packageName'] for app in entrada.relatorio_uso['apps']}
    return {
        'dias_anteriores': resumo_anteriores(dias, entrada),
        'acumulado_do_dia': {
            'dia': dia_local, 'inclui_a_janela_atual': True, 'janelas_com_uso': atual.janelas,
            'apps': {pkg: atual.apps[pkg].model_dump() for pkg in sorted(pacotes & atual.apps.keys())},
        },
    }
