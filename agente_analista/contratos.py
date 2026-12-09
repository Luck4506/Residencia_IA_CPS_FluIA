"""Tipos compartilhados pelo alerta, pelo perfil e pela consulta de uso."""

from datetime import datetime
from typing import Annotated

from pydantic import (
    AwareDatetime,
    BaseModel,
    BeforeValidator,
    ConfigDict,
    StringConstraints,
    ValidationInfo,
    field_validator,
)
from pydantic_core import PydanticCustomError


def ler_horario(valor: object) -> datetime:
    mensagem = 'Informe um horário ISO 8601 com fuso.'

    if not isinstance(valor, str):
        raise PydanticCustomError('horario_invalido', mensagem)

    try:
        return datetime.fromisoformat(valor)
    except ValueError as erro:
        raise PydanticCustomError('horario_invalido', mensagem) from erro


Texto = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1)]
# O AwareDatetime exige o fuso depois que ler_horario converte o texto.
Horario = Annotated[AwareDatetime, BeforeValidator(ler_horario)]


class IntervaloComFuso(BaseModel):
    """Intervalo com início e fim em datas e horários com fuso explícito."""

    model_config = ConfigDict(extra='forbid', strict=True)

    inicio: Horario
    fim: Horario

    @field_validator('fim')
    @classmethod
    def validar_ordem(cls, fim: datetime, info: ValidationInfo) -> datetime:
        # Se o início falhou na validação, o Pydantic já vai apontar o erro nele.
        inicio = info.data.get('inicio')

        if inicio is not None and fim <= inicio:
            raise PydanticCustomError(
                'periodo_invalido',
                'O fim deve ser posterior ao início.',
            )

        return fim


class PeriodoUso(IntervaloComFuso):
    """Intervalo efetivamente medido pelo script que gerou o alerta."""
