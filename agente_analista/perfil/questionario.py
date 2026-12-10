"""Recorte do questionário Android usado nas análises do FluIA Local."""

from typing import Literal

from pydantic import BaseModel, ConfigDict, Field


class ContextoQuestionario(BaseModel):
    model_config = ConfigDict(strict=True, extra='forbid', hide_input_in_errors=True)

    prioridade: list[Literal['study', 'work', 'night', 'intentional', 'understand']] = Field(default_factory=list, max_length=5)
    interrupcoes: list[Literal['study_work', 'bedtime', 'breaks', 'unknown']] = Field(default_factory=list, max_length=4)
    impulso: Literal['rarely', 'sometimes', 'often', 'unknown'] | None = None
    apoio: list[Literal['goal', 'break', 'organize', 'information']] = Field(default_factory=list, max_length=4)

    def caracteristicas(self) -> list[str]:
        prioridades = {
            'study': 'Mais foco ao estudar.',
            'work': 'Mais foco no trabalho.',
            'night': 'Reduzir o uso à noite.',
            'intentional': 'Reduzir aberturas por impulso.',
            'understand': 'Entender os hábitos de uso.',
        }
        interrupcoes = {
            'study_work': 'Declara interrupções durante estudo ou trabalho.',
            'bedtime': 'Declara interrupções antes de dormir.',
            'breaks': 'Declara interrupções nos intervalos do dia.',
            'unknown': 'Ainda não identificou quando ocorrem as interrupções.',
        }
        impulso = {
            'rarely': 'Declara aberturas sem plano raramente.',
            'sometimes': 'Declara aberturas sem plano às vezes.',
            'often': 'Declara aberturas sem plano com frequência.',
            'unknown': 'Ainda não identificou a frequência de aberturas sem plano.',
        }
        caracteristicas = [prioridades[valor] for valor in dict.fromkeys(self.prioridade)]
        caracteristicas.extend(interrupcoes[valor] for valor in dict.fromkeys(self.interrupcoes))
        if self.impulso:
            caracteristicas.append(impulso[self.impulso])
        return caracteristicas

    def preferencias(self) -> list[str]:
        apoios = {
            'goal': 'Prefere um lembrete do objetivo que declarou.',
            'break': 'Prefere opção de pausa.',
            'organize': 'Prefere uma dica para organizar o uso.',
            'information': 'Prefere apenas informações sobre o uso.',
        }
        return [apoios[valor] for valor in dict.fromkeys(self.apoio)]
