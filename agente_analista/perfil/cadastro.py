"""Cadastro local validado e consulta de perfis para o Analista."""

from collections.abc import Callable
from contextlib import contextmanager
from datetime import date, datetime, timedelta, timezone
from fcntl import LOCK_EX, flock
import json
import os
from pathlib import Path
import re
import stat
from typing import Annotated, Literal
from uuid import uuid4

from pydantic import BaseModel, ConfigDict, Field, StringConstraints, model_validator

from agente_analista.perfil.checkins import RETENCAO_CHECKINS, CheckinDiario, RespostasCheckin, resumir_checkins, zona_checkin
from agente_analista.perfil.historico import (
    LIMITE_EVENTOS_MONITOR, MENSAGEM_PAUSA_DEMO, MINIMO_DIAS_RECORRENCIA, RETENCAO_MONITOR,
    Adesao, AlertaObservado, ApresentacaoSimulada, ConfirmacaoSintetica, EscopoMonitor,
    DiarioCenarios, HistoricoMonitor, RegistroMonitor, RodadaMonitor, dias_confirmados, medir_adesao, registrar_resultado_interno,
)
from agente_analista.integracao_android import EntradaMonitor, HoraLocal, LimitacaoSilencio, PerfilIntegracao, PeriodoSilencio
from agente_analista.perfil.questionario import ContextoQuestionario
from agente_analista.perfil.medicoes import acumular_janela, resumo_para_analise
from agente_analista.perfil.contrato import ConsentimentosPerfil, MetaUso


DIRETORIO_PERFIS = Path.home() / 'Library' / 'Application Support' / 'FluIA' / 'perfis-analista'
DIRETORIO_ANTERIOR = Path(__file__).resolve().parents[2] / '.runtime' / 'perfis-analista'
REVISOES_CHECKINS = {'revisao_personalizacao_checkins', 'revisao_repasse_checkins'}
CAMPOS_CHECKINS = {'checkins', 'consentimento_checkins', 'personalizacao_checkins', 'repasse_checkins'}
PADRAO_ID = r'[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}'
PacoteAndroid = Annotated[
    str,
    StringConstraints(max_length=255, pattern=r'^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z][a-zA-Z0-9_]*)+$'),
]
PacotesAndroid = Annotated[list[PacoteAndroid], Field(max_length=20)]
Minutos = Annotated[int, Field(ge=0, le=1440)]
Preferencia = Literal['reducao_gradual', 'manter_apps_acessiveis', 'preservar_mensagens_importantes']

PREFERENCIAS = {
    'reducao_gradual': 'Reduzir o uso gradualmente.',
    'manter_apps_acessiveis': 'Manter os aplicativos acessíveis.',
    'preservar_mensagens_importantes': 'Preservar mensagens importantes.',
}


def validar_id(usuario_id: str) -> str:
    if not re.fullmatch(PADRAO_ID, usuario_id):
        raise ValueError('Use o identificador UUID local gerado pelo cadastro.')
    return usuario_id


class SilencioLocal(PeriodoSilencio):
    contexto: Literal['preferencia_usuario'] = 'preferencia_usuario'
    dias_da_semana: Annotated[list[Annotated[int, Field(ge=1, le=7)]], Field(min_length=1, max_length=7)]


class CadastroPerfil(BaseModel):
    model_config = ConfigDict(strict=True, extra='forbid', hide_input_in_errors=True)

    usuario_id: Annotated[str, StringConstraints(pattern=f'^{PADRAO_ID}$')]
    preferencias: list[Preferencia] = Field(default_factory=list, max_length=3)
    questionario: ContextoQuestionario = Field(default_factory=ContextoQuestionario)
    monitor_intervalo_min: Annotated[int, Field(ge=5, le=60)] = 15
    aplicativos_meta: PacotesAndroid = Field(default_factory=list)
    limite_diario_minutos: Minutos | None = None
    reduzir_interrupcoes_estudo: bool = False
    aplicativos_estudo: PacotesAndroid = Field(default_factory=list)
    horario_habitual_dormir: HoraLocal | None = None
    aplicativos_estudo_declarados: PacotesAndroid = Field(default_factory=list)
    aplicativos_de_trabalho: PacotesAndroid = Field(default_factory=list)
    silencio: SilencioLocal | None = None
    consentimentos: ConsentimentosPerfil = Field(default_factory=ConsentimentosPerfil)
    consentimento_checkins: bool = False
    personalizacao_checkins: bool = False
    repasse_checkins: bool = False
    revisao_personalizacao_checkins: Annotated[int, Field(ge=0, repr=False)] = 0
    revisao_repasse_checkins: Annotated[int, Field(ge=0, repr=False)] = 0
    checkins: list[CheckinDiario] = Field(default_factory=list, max_length=33, repr=False)
    monitor: HistoricoMonitor = Field(default_factory=HistoricoMonitor, repr=False)

    @model_validator(mode='after')
    def validar_metas(self):
        if self.limite_diario_minutos is not None and not self.aplicativos_meta:
            raise ValueError('O limite diário precisa de pelo menos um aplicativo.')
        if self.aplicativos_estudo and not self.reduzir_interrupcoes_estudo:
            raise ValueError('Os aplicativos de estudo precisam de uma meta de estudo.')
        if (self.checkins or self.personalizacao_checkins) and not self.consentimento_checkins:
            raise ValueError('Os check-ins e a personalização exigem autorização para o histórico.')
        if self.repasse_checkins and not self.personalizacao_checkins:
            raise ValueError('O repasse exige autorização para personalizar com os check-ins.')
        dias = {item.registrado_em.date() for item in self.checkins}
        if len(dias) != len(self.checkins):
            raise ValueError('Guarde apenas um check-in por data local.')
        return self

    def definir_repasse(self, permitir: bool) -> None:
        if self.repasse_checkins != permitir:
            self.repasse_checkins = permitir
            self.revisao_repasse_checkins += 1

    def definir_personalizacao(self, permitir: bool) -> None:
        if self.personalizacao_checkins != permitir:
            self.personalizacao_checkins = permitir
            self.revisao_personalizacao_checkins += 1
        if not permitir:
            self.definir_repasse(False)

    def para_analista(self) -> PerfilIntegracao:
        """Converte as respostas em descrições fixas usadas pelo Analista."""
        metas = []
        if self.aplicativos_meta:
            limite = self.limite_diario_minutos
            descricao = (
                'Reduzir o tempo de uso do aplicativo.'
                if limite is None else f'Limitar o uso do aplicativo a {limite} minutos por dia.'
            )
            metas.append(MetaUso(
                descricao=descricao, aplicativos=self.aplicativos_meta, limite_diario_minutos=limite,
            ))
        if self.reduzir_interrupcoes_estudo:
            metas.append(MetaUso(
                descricao='Reduzir as interrupções durante o estudo.',
                contexto='estudo', aplicativos=self.aplicativos_estudo,
            ))

        limitacoes = []
        if self.silencio:
            limitacoes.append(LimitacaoSilencio(
                id='silencio_local', codigo='bloquear_notificacoes_fluia',
                descricao='Respeitar o horário de silêncio configurado no FluIA.',
                periodo=self.silencio,
            ))

        return PerfilIntegracao(
            usuario_id=self.usuario_id, metas=metas, limitacoes=limitacoes,
            preferencias=[PREFERENCIAS[chave] for chave in self.preferencias] + self.questionario.preferencias(),
            habitos_uso=self.questionario.caracteristicas(),
            aplicativos_de_trabalho=self.aplicativos_de_trabalho, consentimentos=self.consentimentos,
            horario_habitual_dormir=self.horario_habitual_dormir,
            aplicativos_estudo_declarados=self.aplicativos_estudo_declarados,
        )


def campos_unicos(pares: list[tuple]) -> dict:
    campos = dict(pares)
    if len(campos) != len(pares):
        raise ValueError('O JSON tem campos duplicados.')
    return campos


class BasePerfisLocal:
    """Guarda um JSON privado por identificador local."""

    def __init__(
        self,
        diretorio: Path = DIRETORIO_PERFIS,
        *,
        diretorio_anterior: Path | None = None,
        agora: Callable[[], datetime] = lambda: datetime.now(timezone.utc),
        relogio_cenarios: Callable[[], datetime] | None = None,
        referencia_checkins_cenarios: Callable[[], datetime] | None = None,
    ):
        self.diretorio = diretorio
        self.diretorio_anterior = diretorio_anterior
        if diretorio == DIRETORIO_PERFIS and diretorio_anterior is None:
            self.diretorio_anterior = DIRETORIO_ANTERIOR
        self.agora = agora
        self._relogio_cenarios = relogio_cenarios
        self._referencia_checkins_cenarios = referencia_checkins_cenarios

    def _diario(self, cadastro: CadastroPerfil) -> HistoricoMonitor | DiarioCenarios:
        return cadastro.monitor.cenarios if self._relogio_cenarios is not None else cadastro.monitor

    def _atualizar_diario_cenarios(self, cadastro: CadastroPerfil, instante: datetime) -> None:
        if self._relogio_cenarios is not None:
            diario = cadastro.monitor.cenarios
            diario.atualizado_em = instante
            diario.expirar_janelas(self._relogio_cenarios() - RETENCAO_MONITOR)

    def limpar_cenarios(self, usuario_id: str) -> CadastroPerfil | None:
        def alterar(cadastro: CadastroPerfil, _instante: datetime) -> None:
            cadastro.monitor.cenarios = DiarioCenarios()

        return self._editar(usuario_id, alterar)

    @staticmethod
    def _conferir_pai(diretorio: Path) -> None:
        pai = diretorio.parent.lstat()
        if not stat.S_ISDIR(pai.st_mode) or pai.st_uid != os.getuid() or pai.st_mode & 0o022:
            raise PermissionError('Confira a propriedade e as permissões do diretório de execução.')

    @classmethod
    def conferir_diretorio(cls, diretorio: Path) -> None:
        cls._conferir_pai(diretorio)
        estado = diretorio.lstat()
        if not stat.S_ISDIR(estado.st_mode) or estado.st_uid != os.getuid() or estado.st_mode & 0o077:
            raise PermissionError('O diretório dos perfis deve pertencer ao usuário e ser privado (0700).')

    @contextmanager
    def _travar(self):
        self.diretorio.parent.mkdir(mode=0o700, exist_ok=True)
        self._conferir_pai(self.diretorio)
        self.diretorio.mkdir(mode=0o700, exist_ok=True)
        self.conferir_diretorio(self.diretorio)
        descritor = os.open(self.diretorio, os.O_RDONLY | os.O_NOFOLLOW | os.O_DIRECTORY)
        try:
            # Bloqueia o diretório estável, pois os JSONs são substituídos atomicamente.
            flock(descritor, LOCK_EX)
            yield descritor
        finally:
            os.close(descritor)

    def _ler_em(self, diretorio: Path, usuario_id: str) -> CadastroPerfil | None:
        caminho = diretorio / f'{usuario_id}.json'
        try:
            self.conferir_diretorio(diretorio)
            # Evita seguir links ou bloquear caso o arquivo tenha sido trocado por um FIFO.
            descritor = os.open(caminho, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
        except FileNotFoundError:
            return None

        try:
            with os.fdopen(descritor, encoding='utf-8') as arquivo:
                estado = os.fstat(arquivo.fileno())
                if (
                    not stat.S_ISREG(estado.st_mode) or estado.st_uid != os.getuid()
                    or estado.st_mode & 0o077 or estado.st_nlink != 1
                ):
                    raise PermissionError('O arquivo do perfil deve pertencer ao usuário e ser privado (0600).')
                cadastro = CadastroPerfil.model_validate(json.load(arquivo, object_pairs_hook=campos_unicos))
        except (ValueError, RecursionError, OverflowError):
            raise ValueError('O JSON do perfil local é inválido.') from None

        if cadastro.usuario_id != usuario_id:
            raise ValueError('O identificador no JSON não corresponde ao arquivo do perfil.')
        return cadastro

    def _ler_atual(self, usuario_id: str) -> CadastroPerfil | None:
        cadastro = self._ler_em(self.diretorio, usuario_id)
        if cadastro is None and self.diretorio_anterior is not None:
            cadastro = self._ler_em(self.diretorio_anterior, usuario_id)
            if cadastro is None:
                # O primeiro caminho pode ter sido criado durante a migração.
                cadastro = self._ler_em(self.diretorio, usuario_id)
        return cadastro

    @staticmethod
    def _reter(cadastro: CadastroPerfil, instante: datetime) -> None:
        limite = instante.astimezone(timezone.utc) - RETENCAO_CHECKINS
        cadastro.checkins = [item for item in cadastro.checkins if item.registrado_em > limite]
        limite_monitor = instante.astimezone(timezone.utc) - RETENCAO_MONITOR
        if cadastro.monitor.cenarios.atualizado_em and cadastro.monitor.cenarios.atualizado_em <= limite_monitor:
            cadastro.monitor.cenarios = DiarioCenarios()
        cadastro.monitor.medicoes = {
            chave: dia for chave, dia in cadastro.monitor.medicoes.items() if dia.primeiro_inicio > limite_monitor
        }
        cadastro.monitor.eventos = {
            chave: registro for chave, registro in cadastro.monitor.eventos.items()
            if registro.alerta.ocorrido_em > limite_monitor
        }

    def _temporario(self, usuario_id: str) -> Path:
        return self.diretorio / f'.perfil-{usuario_id}.tmp'

    @staticmethod
    def _tem_expirados(cadastro: CadastroPerfil | None, instante: datetime) -> bool:
        limite = instante.astimezone(timezone.utc) - RETENCAO_CHECKINS
        if cadastro is None:
            return False
        limite_monitor = instante.astimezone(timezone.utc) - RETENCAO_MONITOR
        atualizado_cenarios = cadastro.monitor.cenarios.atualizado_em
        return bool(atualizado_cenarios and atualizado_cenarios <= limite_monitor) or any(
            item.registrado_em <= limite for item in cadastro.checkins
        ) or any(
            item.alerta.ocorrido_em <= limite_monitor for item in cadastro.monitor.eventos.values()
        ) or any(dia.primeiro_inicio <= limite_monitor for dia in cadastro.monitor.medicoes.values())

    def ler(self, usuario_id: str) -> CadastroPerfil | None:
        usuario_id = validar_id(usuario_id)
        temporario = self._temporario(usuario_id)
        try:
            self.conferir_diretorio(self.diretorio)
            temporario.lstat()
        except FileNotFoundError:
            cadastro = self._ler_atual(usuario_id)
            if not self._tem_expirados(cadastro, self.agora()):
                return cadastro

        with self._travar() as descritor:
            # Se houve interrupção, remove apenas o temporário privado deste UUID.
            self._limpar_temporario(usuario_id, descritor)
            cadastro = self._ler_atual(usuario_id)
            instante = self.agora()
            if cadastro is not None and self._tem_expirados(cadastro, instante):
                self._reter(cadastro, instante)
                self._salvar(cadastro, descritor)
            return cadastro

    def consultar(self, usuario_id: str) -> PerfilIntegracao | None:
        cadastro = self.ler(usuario_id)
        return cadastro.para_analista() if cadastro else None

    def consultar_com_checkins(
        self, usuario_id: str, referencia: datetime,
    ) -> tuple[PerfilIntegracao | None, dict | None]:
        cadastro = self.ler(usuario_id)
        if cadastro is None:
            return None, None
        if self._referencia_checkins_cenarios is not None:
            # O uso simulado tem seu relógio civil; o check-in pessoal mantém o instante de coleta.
            referencia = self._referencia_checkins_cenarios().astimezone(referencia.tzinfo)
        resumo = {'status': 'sem_consentimento'}
        if cadastro.consentimento_checkins:
            resumo = resumir_checkins(
                cadastro.checkins, referencia, personalizar=cadastro.personalizacao_checkins,
                repassar=cadastro.repasse_checkins,
            )
            # As revisões invalidam rodadas iniciadas antes de uma revogação e nova autorização.
            resumo['_revisao_personalizacao'] = cadastro.revisao_personalizacao_checkins
            resumo['_revisao_repasse'] = cadastro.revisao_repasse_checkins
        return cadastro.para_analista(), resumo

    def _remover_anterior(self, usuario_id: str) -> None:
        if self.diretorio_anterior is not None:
            try:
                self.conferir_diretorio(self.diretorio_anterior)
                (self.diretorio_anterior / f'{usuario_id}.json').unlink(missing_ok=True)
            except FileNotFoundError:
                pass

    def _limpar_temporario(self, usuario_id: str, descritor: int) -> None:
        try:
            self._temporario(usuario_id).unlink()
        except FileNotFoundError:
            return
        os.fsync(descritor)

    def _salvar(self, cadastro: CadastroPerfil, descritor: int) -> None:
        cadastro = CadastroPerfil.model_validate(cadastro.model_dump())
        caminho = self.diretorio / f'{cadastro.usuario_id}.json'
        temporario = self._temporario(cadastro.usuario_id)
        try:
            fd = os.open(temporario, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW, 0o600)
            with os.fdopen(fd, 'w', encoding='utf-8') as arquivo:
                # Perfil legado permanece legível pelo backend anterior enquanto não tiver diário de cenários.
                excluir = {'monitor': {'cenarios'}} if not cadastro.monitor.cenarios.atualizado_em else None
                arquivo.write(cadastro.model_dump_json(indent=2, exclude=excluir) + '\n')
                arquivo.flush()
                os.fsync(arquivo.fileno())
            os.replace(temporario, caminho)
            os.fsync(descritor)
            # O arquivo anterior só é removido depois de gravar o novo.
            self._remover_anterior(cadastro.usuario_id)
        finally:
            self._limpar_temporario(cadastro.usuario_id, descritor)

    def gravar(
        self, cadastro: CadastroPerfil, *, exigir_existente: bool = False,
        atualizar_consentimentos: Callable[[CadastroPerfil], None] | None = None,
    ) -> None:
        """Cria ou atualiza os campos permanentes, preservando o consentimento e os check-ins."""
        campos_protegidos = CAMPOS_CHECKINS | REVISOES_CHECKINS | {'monitor'}
        permanentes = cadastro.model_dump(exclude=campos_protegidos)
        cadastro = CadastroPerfil.model_validate(permanentes)
        with self._travar() as descritor:
            self._limpar_temporario(cadastro.usuario_id, descritor)
            atual = self._ler_atual(cadastro.usuario_id)
            if exigir_existente and atual is None:
                raise ValueError('O perfil foi excluído. Cadastre um novo perfil para continuar.')
            if atual is not None:
                self._reter(atual, self.agora())
                for campo in campos_protegidos:
                    setattr(cadastro, campo, getattr(atual, campo))
            if atualizar_consentimentos is not None:
                atualizar_consentimentos(cadastro)
            self._salvar(cadastro, descritor)

    def _editar(
        self, usuario_id: str, alterar: Callable[[CadastroPerfil, datetime], bool | None],
    ) -> CadastroPerfil | None:
        usuario_id = validar_id(usuario_id)
        with self._travar() as descritor:
            self._limpar_temporario(usuario_id, descritor)
            cadastro = self._ler_atual(usuario_id)
            if cadastro is not None:
                instante = self.agora()
                havia_expirados = self._tem_expirados(cadastro, instante)
                self._reter(cadastro, instante)
                alterado = alterar(cadastro, instante)
                if alterado is not False or havia_expirados:
                    self._salvar(cadastro, descritor)
            return cadastro

    def atualizar_preferencias(
        self, usuario_id: str, preferencias: list[Preferencia], questionario: ContextoQuestionario | None = None,
    ) -> CadastroPerfil | None:
        def alterar(cadastro: CadastroPerfil, _instante: datetime) -> None:
            cadastro.preferencias = preferencias
            if questionario is not None and cadastro.consentimentos.analisar_uso_android:
                cadastro.questionario = questionario

        return self._editar(usuario_id, alterar)

    def consentir_checkins(self, usuario_id: str, permitir: bool) -> CadastroPerfil | None:
        if type(permitir) is not bool:
            raise ValueError('Informe se autoriza o histórico de check-ins.')

        def alterar(cadastro: CadastroPerfil, _instante: datetime) -> None:
            cadastro.consentimento_checkins = permitir
            if not permitir:
                cadastro.checkins.clear()
                cadastro.definir_personalizacao(False)

        return self._editar(usuario_id, alterar)

    def consentir_uso_checkins(
        self, usuario_id: str, escopo: Literal['personalizacao', 'repasse'], permitir: bool,
    ) -> CadastroPerfil | None:
        if escopo not in {'personalizacao', 'repasse'} or type(permitir) is not bool:
            raise ValueError('Informe a autorização de personalização ou repasse dos check-ins.')

        def alterar(cadastro: CadastroPerfil, _instante: datetime) -> None:
            if escopo == 'personalizacao':
                if permitir and not cadastro.consentimento_checkins:
                    raise ValueError('Autorize o histórico antes de ativar a personalização.')
                cadastro.definir_personalizacao(permitir)
            else:
                if permitir and not cadastro.personalizacao_checkins:
                    raise ValueError('Autorize a personalização antes de ativar o repasse.')
                cadastro.definir_repasse(permitir)

        return self._editar(usuario_id, alterar)

    def registrar_checkin(self, usuario_id: str, fuso: str, respostas: RespostasCheckin) -> CadastroPerfil | None:
        zona = zona_checkin(fuso)

        def alterar(cadastro: CadastroPerfil, instante: datetime) -> None:
            if not cadastro.consentimento_checkins:
                raise ValueError('Autorize o histórico antes de registrar um check-in.')
            local = instante.astimezone(zona)
            item = CheckinDiario(registrado_em=local, fuso=fuso, respostas=respostas)
            # O registro atual só substitui outro da mesma data local.
            cadastro.checkins = [
                anterior for anterior in cadastro.checkins
                if anterior.registrado_em.date() != local.date()
            ]
            cadastro.checkins.append(item)
            cadastro.checkins.sort(key=lambda anterior: anterior.registrado_em.astimezone(timezone.utc))

        return self._editar(usuario_id, alterar)

    def apagar_checkins(self, usuario_id: str, dia: date | None = None) -> CadastroPerfil | None:
        def alterar(cadastro: CadastroPerfil, _instante: datetime) -> None:
            cadastro.checkins = [
                item for item in cadastro.checkins if dia is not None and item.registrado_em.date() != dia
            ]

        return self._editar(usuario_id, alterar)

    def consentir_monitor(self, usuario_id: str, escopo: EscopoMonitor, permitir: bool) -> CadastroPerfil | None:
        if escopo not in {'historico', 'repasse'} or type(permitir) is not bool:
            raise ValueError('Informe o escopo e a autorização para o monitor.')

        def alterar(cadastro: CadastroPerfil, _instante: datetime) -> None:
            if escopo == 'historico':
                cadastro.monitor.definir_historico(permitir)
            else:
                if permitir and not cadastro.monitor.autorizado:
                    raise ValueError('Autorize o histórico do monitor antes de ativar o repasse.')
                cadastro.monitor.definir_repasse(permitir)

        return self._editar(usuario_id, alterar)

    def apagar_monitor(self, usuario_id: str) -> CadastroPerfil | None:
        return self._editar(usuario_id, lambda cadastro, _instante: cadastro.monitor.limpar())

    def registrar_alerta(
        self, usuario_id: str, alerta: AlertaObservado, *, confirmado: bool,
    ) -> RodadaMonitor | None:
        rodada = None

        def alterar(cadastro: CadastroPerfil, instante: datetime) -> bool:
            nonlocal rodada
            monitor = cadastro.monitor
            if not monitor.autorizado or not cadastro.consentimentos.analisar_uso_android:
                return False
            self._atualizar_diario_cenarios(cadastro, instante)
            diario = self._diario(cadastro)
            existente = diario.eventos.get(alerta.alerta_id)
            if existente is not None and existente.alerta != alerta:
                raise ValueError('O ID já pertence a um alerta diferente neste perfil.')
            if existente is None:
                relogio = self._relogio_cenarios() if self._relogio_cenarios else instante
                if not relogio - RETENCAO_MONITOR < alerta.ocorrido_em <= relogio:
                    return False
                if len(diario.eventos) >= LIMITE_EVENTOS_MONITOR:
                    raise ValueError('O perfil atingiu o limite de eventos retidos do monitor.')
                registro = RegistroMonitor(alerta=alerta, confirmado=confirmado)
                diario.eventos[alerta.alerta_id] = registro
            else:
                registro = existente
            rodada = RodadaMonitor(
                registro, existente is None, monitor.revisao_historico,
                monitor.revisao_repasse, monitor.repasse_autorizado,
            )
            return existente is None

        self._editar(usuario_id, alterar)
        return rodada

    @staticmethod
    def _repasse_monitor_vigente(cadastro: CadastroPerfil, rodada: RodadaMonitor) -> bool:
        monitor = cadastro.monitor
        return (
            cadastro.consentimentos.analisar_uso_android and cadastro.consentimentos.consultar_acao
            and rodada.repasse_autorizado and monitor.repasse_autorizado
            and monitor.revisao_repasse == rodada.revisao_repasse
        )

    def finalizar_alerta(
        self, usuario_id: str, rodada: RodadaMonitor, resultado: dict, *, dias_repassados: int | None = None,
    ) -> bool:
        compativel = dias_repassados is None

        def alterar(cadastro: CadastroPerfil, _instante: datetime) -> bool:
            nonlocal compativel
            monitor = cadastro.monitor
            diario = self._diario(cadastro)
            registro = diario.eventos.get(rodada.registro.alerta.alerta_id)
            if registro is None or monitor.revisao_historico != rodada.revisao_historico:
                return False

            # Confere o contexto enviado sob a mesma trava usada para gravar a proposta.
            compativel = dias_repassados is None or (
                self._repasse_monitor_vigente(cadastro, rodada)
                and dias_confirmados(diario, registro) == dias_repassados
            )
            if registro.encaminhamento is not None:
                return False
            if compativel:
                registrar_resultado_interno(registro, resultado)
            else:
                registro.encaminhamento = 'contexto_monitor_alterado'
            return True

        self._editar(usuario_id, alterar)
        return compativel

    def registrar_medicao(self, usuario_id: str, entrada: EntradaMonitor) -> bool:
        registrado = True

        def alterar(cadastro: CadastroPerfil, _instante: datetime) -> bool:
            nonlocal registrado
            if not cadastro.consentimentos.analisar_uso_android or not cadastro.consentimentos.monitorar_uso_android:
                raise PermissionError('A autorização do monitor mudou.')
            if not cadastro.monitor.medicoes_autorizadas:
                return False
            self._atualizar_diario_cenarios(cadastro, _instante)
            registrado = acumular_janela(self._diario(cadastro).medicoes, entrada)
            return registrado

        return self._editar(usuario_id, alterar) is not None and registrado

    def resumo_medicoes(self, usuario_id: str, entrada: EntradaMonitor, *, para_acao: bool) -> dict:
        cadastro = self.ler(usuario_id)
        if not cadastro or not cadastro.monitor.medicoes_autorizadas:
            return {}
        if not cadastro.consentimentos.analisar_uso_android or not cadastro.consentimentos.monitorar_uso_android:
            return {}
        if para_acao and not cadastro.monitor.repasse_autorizado:
            return {}
        return resumo_para_analise(self._diario(cadastro).medicoes, entrada)

    def recorrencia_monitor(self, usuario_id: str, rodada: RodadaMonitor, *, para_acao: bool = False) -> int | None:
        cadastro = self.ler(usuario_id)
        if cadastro is None or not cadastro.consentimentos.analisar_uso_android:
            return None
        monitor = cadastro.monitor
        diario = self._diario(cadastro)
        registro = diario.eventos.get(rodada.registro.alerta.alerta_id)
        if registro is None or not monitor.autorizado or monitor.revisao_historico != rodada.revisao_historico:
            return None
        if para_acao and not self._repasse_monitor_vigente(cadastro, rodada):
            return None
        dias = dias_confirmados(diario, registro)
        return dias if not para_acao or dias >= MINIMO_DIAS_RECORRENCIA else None

    def apresentar_pausa_demo(self, usuario_id: str, alerta_id: str, exibir: Callable[[str], None]) -> RegistroMonitor:
        resultado = None

        def alterar(cadastro: CadastroPerfil, instante: datetime) -> bool:
            nonlocal resultado
            registro = cadastro.monitor.eventos.get(alerta_id)
            if (
                not cadastro.monitor.autorizado or not cadastro.consentimentos.consultar_acao
                or not cadastro.consentimentos.analisar_uso_android or registro is None
                or registro.alerta.origem != 'SIMULATED' or registro.revisao != 'aceita'
                or registro.sugestao is None or registro.sugestao.pausa_demo_minutos is None
            ):
                raise ValueError('Não há sugestão de pausa simulada e revisada para esse alerta.')
            if cadastro.silencio and cadastro.silencio.vigente(instante):
                raise ValueError('O perfil está em horário de silêncio.')
            resultado = registro
            if registro.apresentacao is None:
                if instante < registro.alerta.ocorrido_em:
                    raise ValueError('A apresentação precisa ocorrer depois do alerta.')
                # A janela começa quando a exibição termina, mesmo se a saída estiver lenta.
                exibir(MENSAGEM_PAUSA_DEMO)
                inicio = self.agora()
                if inicio < instante or (cadastro.silencio and cadastro.silencio.vigente(inicio)):
                    raise ValueError('A apresentação não pôde ser confirmada fora do silêncio.')
                fim = inicio.astimezone(timezone.utc) + timedelta(minutes=registro.sugestao.pausa_demo_minutos)
                registro.apresentacao = ApresentacaoSimulada(inicio=inicio.isoformat(), fim=fim.isoformat())
                return True
            return False

        self._editar(usuario_id, alterar)
        if resultado is None:
            raise ValueError('Perfil local não encontrado.')
        return resultado

    def confirmar_adesao(self, usuario_id: str, confirmacao: ConfirmacaoSintetica) -> Adesao:
        estado: Adesao = 'nao_verificado'
        bruto = confirmacao.relatorio_uso
        if bruto.get('source') != 'SIMULATED' or bruto.get('userId') != usuario_id:
            return estado

        def alterar(cadastro: CadastroPerfil, instante: datetime) -> bool:
            nonlocal estado
            registro = cadastro.monitor.eventos.get(confirmacao.alerta_id)
            if (
                not cadastro.monitor.autorizado or not cadastro.consentimentos.analisar_uso_android
                or registro is None or registro.sugestao is None or registro.sugestao.id != confirmacao.sugestao_id
            ):
                return False
            # Uma confirmação repetida ou insuficiente não substitui a primeira evidência suficiente.
            if registro.adesao == 'nao_verificado':
                novo_estado = medir_adesao(registro, confirmacao, usuario_id, instante)
                if novo_estado != 'nao_verificado':
                    registro.adesao = novo_estado
                    registro.verificada_em = instante
                    estado = novo_estado
                    return True
            estado = registro.adesao
            return False

        self._editar(usuario_id, alterar)
        return estado

    def excluir(self, usuario_id: str) -> None:
        usuario_id = validar_id(usuario_id)
        with self._travar() as descritor:
            self._limpar_temporario(usuario_id, descritor)
            # Remover primeiro a cópia anterior evita que ela reapareça na leitura.
            self._remover_anterior(usuario_id)
            (self.diretorio / f'{usuario_id}.json').unlink(missing_ok=True)
            os.fsync(descritor)


def novo_id() -> str:
    return str(uuid4())
