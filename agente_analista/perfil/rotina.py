"""Relaciona horários observados a uma declaração civil de rotina, sem inferir sono."""

from datetime import datetime, time, timedelta, timezone
from zoneinfo import ZoneInfo


def contexto_horario_monitor(analise: dict, perfil: dict, uso: dict, fuso: str) -> dict:
    zona = ZoneInfo(fuso)
    fim = datetime.fromisoformat(analise['periodo_uso']['fim']).astimezone(zona)
    inicio = datetime.fromisoformat(analise['periodo_uso']['inicio']).astimezone(zona)
    evento = analise.get('evento_aplicativo') or {}
    principal = next((app for app in uso.get('aplicativos', []) if app['pacote'] == evento.get('pacote')), {})
    continuo = principal.get('maior_continuo_ms')
    # Com mais de um trecho, o maior pode ser anterior à retomada que estava ativa no fim.
    em_curso = bool(continuo and principal.get('em_curso_no_fim') and principal['trechos_observados'] == 1)
    if em_curso:
        inicio = (fim.astimezone(timezone.utc) - timedelta(milliseconds=continuo)).astimezone(zona)
    contexto = {
        'fuso': fuso, 'inicio_local': inicio.isoformat(), 'fim_local': fim.isoformat(),
        'escopo': 'trecho_continuo_observado' if em_curso else 'janela_do_monitor',
    }
    habitual = perfil.get('horario_habitual_dormir')
    if habitual:
        hora = time.fromisoformat(habitual)
        dia = fim.date()
        candidatos = [datetime.combine(dia + timedelta(days=i), hora, tzinfo=zona) for i in (-1, 0, 1)]
        referencia = min(candidatos, key=lambda item: (abs(item.timestamp() - fim.timestamp()), item.timestamp()))
        contexto.update(
            referencia_habitual_local=referencia.isoformat(),
            horario_habitual_no_intervalo=inicio.timestamp() <= referencia.timestamp() < fim.timestamp(),
            inicio_minutos_da_referencia=round((inicio.timestamp() - referencia.timestamp()) / 60, 1),
            fim_minutos_da_referencia=round((fim.timestamp() - referencia.timestamp()) / 60, 1),
        )
    return contexto
