"""Gerencie o perfil privado e os check-ins locais do FluIA pelo terminal."""

import argparse
from datetime import date
import re
import sys

from pydantic import TypeAdapter, ValidationError

from checkins_analista import LIMITE_TEXTO_CHECKIN, RespostasCheckin, formatar_resumo_checkins, zona_checkin
from integracao_android import HoraLocal, conferir_fuso
from perfis_analista import ConsentimentosPerfil
from perfis_locais import (
    PREFERENCIAS,
    REVISOES_CHECKINS,
    BasePerfisLocal,
    CadastroPerfil,
    Minutos,
    PacotesAndroid,
    SilencioLocal,
    novo_id,
)


PERGUNTAS_CONSENTIMENTO = {
    'analisar_uso_android': 'Autoriza o Analista a usar o relatório de uso do Android?',
    'prever_pielot': 'Autoriza a estimativa Pielot com o histórico de tempo de uso do aparelho?',
    'estimar_sobrecarga': (
        'Autoriza a estimativa experimental de sobrecarga com indicadores do monitor, '
        'incluindo sono, humor e estresse, se estiverem disponíveis?'
    ),
    'consultar_acao': (
        'Autoriza repassar o diagnóstico e as metas e preferências pertinentes '
        'à Ação para solicitar uma proposta interna?'
    ),
}


def ler_validado(pergunta: str, converter, mensagem: str):
    while True:
        texto = input(pergunta).strip()
        try:
            return converter(texto)
        except ValueError:
            print(mensagem, file=sys.stderr)


def sim_ou_nao(pergunta: str) -> bool:
    def converter(texto: str) -> bool:
        opcoes = {'s': True, 'sim': True, '': False, 'n': False, 'nao': False, 'não': False}
        if texto.casefold() not in opcoes:
            raise ValueError
        return opcoes[texto.casefold()]

    return ler_validado(f'{pergunta} [s/N] ', converter, 'Responda s ou n. Enter equivale a não.')


def lista_separada(texto: str) -> list[str]:
    return list(dict.fromkeys(parte.strip() for parte in texto.split(','))) if texto else []


def ler_apps(pergunta: str) -> list[str]:
    return ler_validado(
        f'{pergunta} (pacotes separados por vírgula, Enter para pular) ',
        lambda texto: TypeAdapter(PacotesAndroid).validate_python(lista_separada(texto)),
        'Informe até 20 pacotes Android válidos, como com.exemplo.app.',
    )


def ler_preferencias() -> list[str]:
    opcoes = {str(numero): chave for numero, chave in enumerate(PREFERENCIAS, 1)}
    for numero, chave in opcoes.items():
        print(f'  {numero}  {PREFERENCIAS[chave]}')

    def converter(texto: str) -> list[str]:
        numeros = lista_separada(texto)
        if any(numero not in opcoes for numero in numeros):
            raise ValueError
        return [opcoes[numero] for numero in numeros]

    return ler_validado(
        'Quais preferências você quer registrar? (números separados por vírgula, Enter para pular) ',
        converter, 'Escolha os números exibidos.',
    )


def ler_silencio() -> SilencioLocal | None:
    if not sim_ou_nao('Deseja reservar uma faixa de silêncio no FluIA?'):
        return None

    def dias_da_semana(texto: str) -> list[int]:
        dias = [int(dia) for dia in lista_separada(texto)] if texto else list(range(1, 8))
        if any(dia not in range(1, 8) for dia in dias):
            raise ValueError
        return sorted(set(dias))

    def validar_hora(texto: str) -> str:
        return TypeAdapter(HoraLocal).validate_python(texto)

    dias = ler_validado(
        'Dias de início (1 segunda a 7 domingo, separados por vírgula, Enter para todos): ',
        dias_da_semana, 'Use números de 1 a 7.',
    )
    inicio = ler_validado('Início (HH:MM): ', validar_hora, 'Informe uma hora de 00:00 a 23:59.')

    def validar_fim(texto: str) -> str:
        fim = validar_hora(texto)
        if fim == inicio:
            raise ValueError
        return fim

    fim = ler_validado('Fim (HH:MM): ', validar_fim, 'Informe uma hora válida diferente do início.')
    fuso = ler_validado(
        'Fuso IANA (por exemplo, America/Sao_Paulo): ', conferir_fuso, 'Informe um fuso IANA válido.',
    )
    return SilencioLocal(dias_da_semana=dias, inicio_local=inicio, fim_local=fim, fuso=fuso)


def preencher(usuario_id: str) -> CadastroPerfil:
    print('Questionário provisório do MVP do FluIA. Use apenas preferências e metas de uso.')
    print('Para os campos opcionais, pressione Enter para pular.')
    preferencias = ler_preferencias()
    apps = ler_apps('Para quais aplicativos você quer reduzir o tempo de uso?')
    limite = None
    if apps:
        limite = ler_validado(
            'Qual é a meta diária em minutos para cada um desses apps? (Enter para pular) ',
            lambda texto: TypeAdapter(Minutos).validate_python(int(texto)) if texto else None,
            'Informe um número inteiro entre 0 e 1440.',
        )
    estudo = sim_ou_nao('Deseja reduzir interrupções durante o estudo?')
    apps_estudo = ler_apps('Quais apps entram nessa meta de estudo? (vazio abrange todos)') if estudo else []
    apps_trabalho = ler_apps('Quais aplicativos você usa para trabalhar?')
    silencio = ler_silencio()

    print('Permissões opcionais. As redes só são usadas com a análise do Android autorizada.')
    print('A proposta da Ação é revisada internamente. O terminal encerra na decisão de revisão.')
    consentimentos = ConsentimentosPerfil(**{
        campo: sim_ou_nao(pergunta) for campo, pergunta in PERGUNTAS_CONSENTIMENTO.items()
    })

    return CadastroPerfil(
        usuario_id=usuario_id, preferencias=preferencias, aplicativos_meta=apps, limite_diario_minutos=limite,
        reduzir_interrupcoes_estudo=estudo, aplicativos_estudo=apps_estudo, aplicativos_de_trabalho=apps_trabalho,
        silencio=silencio, consentimentos=consentimentos,
    )


def ler_checkin() -> RespostasCheckin | None:
    print('Check-in de hoje. Enter pula a pergunta. Um novo registro substitui o da mesma data local.')
    print('Nos textos opcionais, evite nomes, contatos e informações clínicas.')

    def horas(texto: str) -> float | None:
        if not texto:
            return None
        if not re.fullmatch(r'[0-9]{1,2}(?:[.,][0-9]+)?', texto):
            raise ValueError
        valor = float(texto.replace(',', '.'))
        if not 0 <= valor <= 24:
            raise ValueError
        return valor

    def escolha(pergunta: str, minimo: int, maximo: int) -> int | None:
        opcoes = {str(valor): valor for valor in range(minimo, maximo + 1)}

        def converter(texto: str) -> int | None:
            if not texto:
                return None
            if texto not in opcoes:
                raise ValueError
            return opcoes[texto]

        return ler_validado(pergunta, converter, f'Informe um inteiro entre {minimo} e {maximo}.')

    def texto_opcional(pergunta: str) -> str | None:
        def converter(texto: str) -> str | None:
            if not texto:
                return None
            if len(texto) > LIMITE_TEXTO_CHECKIN or not texto.isprintable():
                raise ValueError
            return texto

        return ler_validado(
            pergunta, converter, f'Use uma única linha de até {LIMITE_TEXTO_CHECKIN} caracteres.',
        )

    respostas = {
        'sono_horas': ler_validado(
            'Quantas horas você dormiu? (0–24, por exemplo 7,5) ', horas,
            'Informe horas entre 0 e 24, com vírgula ou ponto decimal.',
        ),
        'humor': escolha('Como está seu humor? (1 muito baixo, 5 ótimo) ', 1, 5),
        'estresse': escolha('Como está seu estresse? (1 baixo, 5 muito alto) ', 1, 5),
        'janela_foco_ativa': escolha('Está estudando ou trabalhando com foco agora? (0 não, 1 sim) ', 0, 1),
        'relato_usuario': texto_opcional('Como você percebe seu estado hoje? '),
        'meta_usuario': texto_opcional('Qual é seu objetivo de hoje? '),
    }
    if all(valor is None for valor in respostas.values()):
        return None
    return RespostasCheckin(**respostas)


def exigir_perfil[Perfil](cadastro: Perfil | None) -> Perfil:
    if cadastro is None:
        raise ValueError('Perfil local não encontrado. Confira o identificador ou use cadastrar.')
    return cadastro


def main(argv: list[str] | None = None, *, base: BasePerfisLocal | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    comandos = parser.add_subparsers(dest='comando', required=True)
    comandos.add_parser('cadastrar', help='Gera um identificador e grava um perfil pelo questionário.')
    for comando, ajuda in (
        ('consultar', 'Exibe as configurações permanentes e o consentimento do histórico.'),
        ('atualizar', 'Refaz o questionário permanente para o mesmo identificador.'),
        ('consentir-check-ins', 'Solicita autorização separada para guardar o histórico local.'),
        ('revogar-check-ins', 'Desativa o histórico e apaga todos os check-ins desse perfil.'),
    ):
        comandos.add_parser(comando, help=ajuda).add_argument('usuario_id')
    for escopo, ajuda in (
        ('personalizacao', 'Usa sinais agregados nos pareceres do Analista local.'),
        ('repasse', 'Permite incluir sinais agregados numa consulta autorizada à Ação.'),
    ):
        controle = comandos.add_parser(f'{escopo}-check-ins', help=ajuda)
        controle.add_argument('usuario_id')
        controle.add_argument('escolha', choices=('autorizar', 'revogar'))
    registrar = comandos.add_parser('check-in', help='Registra as respostas opcionais de hoje.')
    registrar.add_argument('usuario_id')
    registrar.add_argument('--fuso', required=True, help='Fuso IANA, como America/Sao_Paulo.')
    consulta = comandos.add_parser('consultar-check-ins', help='Exibe o resumo ou o check-in de um dia.')
    consulta.add_argument('usuario_id')
    consulta.add_argument('--dia', type=date.fromisoformat, metavar='AAAA-MM-DD')
    consulta.add_argument('--fuso', help='Fuso IANA para a janela do resumo. O padrão é UTC.')
    apagar = comandos.add_parser('apagar-check-ins', help='Apaga um dia ou todo o histórico desse perfil.')
    apagar.add_argument('usuario_id')
    apagar.add_argument('--dia', type=date.fromisoformat, metavar='AAAA-MM-DD')
    excluir = comandos.add_parser('excluir', help='Apaga o perfil e seus check-ins.')
    excluir.add_argument('usuario_id')
    excluir.add_argument('--confirmar', action='store_true', required=True)
    args = parser.parse_args(argv)
    base = base or BasePerfisLocal()

    try:
        if args.comando == 'cadastrar':
            cadastro = preencher(novo_id())
            base.gravar(cadastro)
            print(f'Perfil local salvo. Identificador: {cadastro.usuario_id}')
        elif args.comando == 'excluir':
            base.excluir(args.usuario_id)
            print('Perfil local excluído.')
        elif args.comando == 'revogar-check-ins':
            exigir_perfil(base.consentir_checkins(args.usuario_id, False))
            print('Histórico desativado e check-ins apagados.')
        elif args.comando in {'personalizacao-check-ins', 'repasse-check-ins'}:
            escopo = args.comando.split('-', 1)[0]
            permitir = args.escolha == 'autorizar'
            if permitir:
                perfil = exigir_perfil(base.ler(args.usuario_id))
                if getattr(perfil, f'{escopo}_checkins'):
                    print(f'Autorização já ativa. Use {args.comando} com a opção revogar para desativar.')
                    return 0
            perguntas = {
                'personalizacao': 'Autoriza usar padrões agregados no parecer do Analista e no Ollama local?',
                'repasse': (
                    'Autoriza enviar à Ação o tipo de sinal, a frequência e as contagens de dias '
                    'quando a consulta for permitida?'
                ),
            }
            if not permitir or sim_ou_nao(perguntas[escopo]):
                exigir_perfil(base.consentir_uso_checkins(args.usuario_id, escopo, permitir))
                print('Autorização registrada.' if permitir else 'Autorização revogada.')
        elif args.comando == 'apagar-check-ins':
            exigir_perfil(base.apagar_checkins(args.usuario_id, args.dia))
            print('Exclusão de check-ins concluída.')
        elif args.comando == 'consultar-check-ins' and args.dia is None:
            instante = base.agora().astimezone(zona_checkin(args.fuso or 'UTC'))
            perfil, resumo = base.consultar_com_checkins(args.usuario_id, instante)
            exigir_perfil(perfil)
            print(formatar_resumo_checkins(resumo))
        else:
            cadastro = exigir_perfil(base.ler(args.usuario_id))
            if args.comando == 'consultar':
                print(cadastro.model_dump_json(indent=2, exclude={'checkins', 'monitor'} | REVISOES_CHECKINS))
            elif args.comando == 'atualizar':
                print('As configurações permanentes serão substituídas ao concluir o questionário.')
                base.gravar(preencher(cadastro.usuario_id), exigir_existente=True)
                print(f'Perfil local salvo. Identificador: {cadastro.usuario_id}')
            elif args.comando == 'consentir-check-ins':
                if cadastro.consentimento_checkins:
                    print('Histórico já autorizado. Use revogar-check-ins para desativar e apagar.')
                elif sim_ou_nao('Autoriza guardar os check-ins localmente por até 30 dias?'):
                    exigir_perfil(base.consentir_checkins(cadastro.usuario_id, True))
                    print('Histórico de check-ins autorizado.')
                else:
                    print('Histórico de check-ins desativado.')
            elif args.comando == 'check-in':
                if not cadastro.consentimento_checkins:
                    raise ValueError('Autorize o histórico com consentir-check-ins antes de registrar um check-in.')
                zona_checkin(args.fuso)
                respostas = ler_checkin()
                if respostas is None:
                    print('Nenhuma resposta informada. O histórico continua igual.')
                else:
                    exigir_perfil(base.registrar_checkin(cadastro.usuario_id, args.fuso, respostas))
                    print('Check-in salvo.')
            elif args.comando == 'consultar-check-ins':
                for item in cadastro.checkins:
                    if item.registrado_em.date() == args.dia:
                        print(item.model_dump_json(indent=2))
                        break
                else:
                    print('Nenhum check-in encontrado para essa data local.')
    except (EOFError, KeyboardInterrupt):
        print('\nOperação interrompida.', file=sys.stderr)
        return 130
    except ValidationError:
        parser.error('A operação contém respostas inválidas.')
    except (OSError, ValueError) as erro:
        parser.error(str(erro))

    return 0


if __name__ == '__main__':
    raise SystemExit(main())
