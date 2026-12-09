"""Estrutura provisória das propostas recebidas do Agente de Ação."""

from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field

from agente_analista.contratos import IntervaloComFuso, Texto


class DadosAcao(BaseModel):
    model_config = ConfigDict(strict=True, extra='forbid')


class ParametrosLembrete(DadosAcao):
    pacote: Texto
    limite_minutos: Annotated[int, Field(gt=0, le=1440)]
    opcional: bool
    mensagem: Texto


class ParametrosNotificacoes(DadosAcao):
    periodo: Literal['estudo', 'dia_inteiro']
    preservar_mensagens_importantes: bool


class ParametrosBloqueio(DadosAcao):
    pacote: Texto
    periodo: Literal['estudo', 'expediente', 'dia_inteiro']


class ParametrosEventoAgenda(IntervaloComFuso):
    calendario_id: Texto
    titulo: Texto
    descricao: Texto | None = None


class ParametrosEnviarNotificacao(DadosAcao):
    mensagem: Texto
    prioridade: Literal['baixa', 'media', 'alta'] = 'media'
    aplicativo: Texto | None = None


class ParametrosConsultarTarefas(DadosAcao):
    categoria: Literal['todas', 'estudo', 'saude', 'trabalho'] = 'todas'


class ParametrosConsultarHistorico(DadosAcao):
    aplicativo: Texto
    dias: Annotated[int, Field(ge=1, le=30)] = 7


class MetodoAcao(DadosAcao):
    acao: Texto


class MetodoLembrete(MetodoAcao):
    tool: Literal['configurar_lembrete_de_uso']
    parametros: ParametrosLembrete


class MetodoNotificacoes(MetodoAcao):
    tool: Literal['silenciar_notificacoes']
    parametros: ParametrosNotificacoes


class MetodoBloqueio(MetodoAcao):
    tool: Literal['bloquear_aplicativo']
    parametros: ParametrosBloqueio


class MetodoEventoAgenda(MetodoAcao):
    tool: Literal['criar_evento_google_agenda']
    parametros: ParametrosEventoAgenda


class MetodoEnviarNotificacao(MetodoAcao):
    tool: Literal['enviar_notificacao']
    parametros: ParametrosEnviarNotificacao


class MetodoConsultarTarefas(MetodoAcao):
    tool: Literal['consultar_tarefas']
    parametros: ParametrosConsultarTarefas


class MetodoConsultarHistorico(MetodoAcao):
    tool: Literal['consultar_historico']
    parametros: ParametrosConsultarHistorico


class JustificativaAcao(DadosAcao):
    motivo: Texto
    evidencias: list[Texto]


class PropostaAcao(DadosAcao):
    metodo_acao: Annotated[
        MetodoLembrete | MetodoNotificacoes | MetodoBloqueio | MetodoEventoAgenda
        | MetodoEnviarNotificacao | MetodoConsultarTarefas | MetodoConsultarHistorico,
        Field(discriminator='tool'),
    ]
    justificativa: JustificativaAcao
