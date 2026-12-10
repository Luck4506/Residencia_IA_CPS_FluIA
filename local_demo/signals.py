"""Projeções com consentimento para as duas redes, sem preencher lacunas."""

from datetime import date, datetime, timedelta
from typing import Annotated, Literal
from zoneinfo import ZoneInfo

from pydantic import BaseModel, ConfigDict, Field

from agente_analista.integracao_android import EntradaMonitor
from agente_analista.perfil.cadastro import CadastroPerfil


class DiaPielot(BaseModel):
    model_config = ConfigDict(strict=True, extra='forbid', hide_input_in_errors=True)

    data: str = Field(pattern=r'^\d{4}-\d{2}-\d{2}$')
    uso_total_minutos: Annotated[float, Field(ge=0, le=1440)] | None


class HistoricoPielot(BaseModel):
    model_config = ConfigDict(strict=True, extra='forbid', hide_input_in_errors=True)

    historico: list[DiaPielot] = Field(min_length=7, max_length=7)


class PielotIndisponivel(BaseModel):
    model_config = ConfigDict(strict=True, extra='forbid', hide_input_in_errors=True)

    status: Literal['indisponivel']


PielotAndroid = HistoricoPielot | PielotIndisponivel


def preparar_sinais(
    perfil: CadastroPerfil, entrada: EntradaMonitor, pielot: PielotAndroid | None,
    *, dados_teste: dict | None = None, exigir_personalizacao: bool = False,
) -> dict:
    if dados_teste is not None:
        return dados_teste

    sinais = {}
    instante = entrada.alerta.horario_alerta
    dia = instante.astimezone(ZoneInfo(entrada.fuso)).date()
    if perfil.consentimentos.prever_pielot and pielot is not None:
        dados = pielot.model_dump()
        if isinstance(pielot, HistoricoPielot):
            esperado = [(dia - timedelta(days=i)).isoformat() for i in range(7, 0, -1)]
            if [item.data for item in pielot.historico] != esperado:
                # Um histórico inválido fica indisponível sem bloquear os demais fatos.
                dados = {'status': 'indisponivel'}
        sinais['pielot'] = dados

    if perfil.consentimentos.estimar_sobrecarga:
        # Somente respostas da mesma data e do mesmo fuso, registradas até a observação.
        # As métricas de app/foco do monitor são recortes e não substituem as da POC.
        medidas = {}
        # Nos cenários, um autorrelato só pode entrar pelo cadastro e com
        # autorização para personalizar. O relógio do cenário não retima o check-in.
        if perfil.consentimento_checkins and (perfil.personalizacao_checkins or not exigir_personalizacao):
            for item in perfil.checkins:
                if item.fuso != entrada.fuso or not _ja_registrado(item.registrado_em, instante, dia, item.fuso):
                    continue
                respostas = item.respostas
                for campo in ('sono_horas', 'humor', 'estresse'):
                    valor = getattr(respostas, campo)
                    if valor is not None:
                        medidas[campo] = valor
        if entrada.alerta.script_origem == 'monitor_foco':
            medidas['janela_foco_ativa'] = 1
        elif entrada.alerta.script_origem == 'android_local_monitor':
            medidas['janela_foco_ativa'] = 0
        sinais['sobrecarga'] = medidas
    return sinais


def _ja_registrado(registrado: datetime, instante: datetime, dia: date, fuso: str) -> bool:
    return registrado <= instante and registrado.astimezone(ZoneInfo(fuso)).date() == dia
