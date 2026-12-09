"""Lê o formato local UsageJson v1 e o adapta à entrada do Analista."""

from datetime import datetime
from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field, model_validator

from agente_analista.contratos import Horario, Texto


class ObjetoUsageJson(BaseModel):
    model_config = ConfigDict(strict=True, extra='forbid', hide_input_in_errors=True)


class JanelaUsageJson(ObjetoUsageJson):
    start: Horario
    end: Horario
    endExclusive: bool

    @model_validator(mode='after')
    def conferir_janela(self):
        if not self.endExclusive or self.start >= self.end:
            raise ValueError('UsageJson exige uma janela crescente com fim exclusivo.')
        return self


class AplicativoUsageJson(ObjetoUsageJson):
    packageName: Texto
    appName: Texto
    foregroundTimeMs: Annotated[int, Field(gt=0)]
    category: str | None
    lastTimeUsed: Horario | None
    observedForegroundEntries: Annotated[int, Field(gt=0)] | None
    firstObservedOpeningAt: Horario | None


class RelatorioUsageJson(ObjetoUsageJson):
    schemaVersion: Annotated[int, Field(ge=1, le=1)]
    status: Literal['success', 'access_denied', 'error']


class UsoDisponivel(RelatorioUsageJson):
    status: Literal['success']
    source: Literal['SIMULATED', 'ANDROID_USAGE_STATS']
    precision: Literal['simulated', 'android_aggregated_not_exact']
    requestedPeriod: JanelaUsageJson
    collectedAt: Horario
    eventsStatus: Literal[
        'NOT_QUERIED', 'UNAVAILABLE', 'NO_RELEVANT_EVENTS_RETURNED', 'OBSERVED_COVERAGE_UNKNOWN',
    ]
    eventsCoverage: Literal['unknown']
    openingCountMethod: Literal['observed_package_transitions_v1']
    filter: Literal['foregroundTimeMs > 0']
    warnings: list[str]
    apps: list[AplicativoUsageJson]

    @model_validator(mode='after')
    def conferir_origem(self):
        esperada = 'simulated' if self.source == 'SIMULATED' else 'android_aggregated_not_exact'
        if self.precision != esperada:
            raise ValueError('A precisão não corresponde à origem informada por UsageJson.')
        for app in self.apps:
            # UsageEventSummary produz a contagem e a primeira retomada juntas.
            primeira = app.firstObservedOpeningAt
            if (primeira is None) != (app.observedForegroundEntries is None):
                raise ValueError('Contagem e primeira retomada devem vir juntas.')
            if primeira is not None and (
                self.eventsStatus != 'OBSERVED_COVERAGE_UNKNOWN'
                or not self.requestedPeriod.start <= primeira < self.requestedPeriod.end
            ):
                raise ValueError('Retomada incompatível com o estado dos eventos ou a janela.')
        return self


class UsoNegado(RelatorioUsageJson):
    status: Literal['access_denied']


class UsoIndisponivel(RelatorioUsageJson):
    status: Literal['error']
    message: str
