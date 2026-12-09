"""Carrega recortes de PDFs e sínteses bibliográficas do Analista."""

import argparse
from functools import lru_cache
from hashlib import sha256
from io import BytesIO
from pathlib import Path
import re
from typing import Literal
from unicodedata import normalize
from urllib.parse import parse_qs, urlsplit

from pydantic import BaseModel, ConfigDict, Field, PositiveInt, TypeAdapter
from pypdf import PdfReader
from pypdf.errors import PdfReadError


CATALOGO = Path(__file__).with_name('fontes') / 'fontes.json'


class Recorte(BaseModel):
    model_config = ConfigDict(frozen=True, extra='forbid')

    pagina: PositiveInt
    inicio: str
    fim: str


class DadosFonte(BaseModel):
    model_config = ConfigDict(extra='forbid')

    chave: str = Field(pattern=r'^[a-z0-9]+(?:-[a-z0-9]+)*$')
    titulo: str
    fonte: str
    doi: str
    url: str
    url_pdf: str
    licenca: str
    url_licenca: str | None
    temas: list[str] = Field(min_length=1)
    populacao: str
    desenho: str
    limites: str

    def metadados(self) -> dict:
        return self.model_dump(include={
            'titulo', 'fonte', 'doi', 'url', 'url_pdf', 'licenca', 'url_licenca',
            'populacao', 'desenho', 'limites',
        })


class Fonte(DadosFonte):
    # Os PDFs do corpus mantêm as exigências de licença, edição e recortes.
    url_licenca: str
    sha256: str = Field(pattern=r'^[a-f0-9]{64}$')
    recortes: tuple[Recorte, ...] = Field(min_length=1)


class Referencia(DadosFonte):
    natureza: Literal['modelo_conceitual', 'estudo_clinico']
    papel: Literal['principal', 'complementar']
    publicacao: str
    paginas_publicacao: str
    sintese: str = Field(min_length=1)
    consultas: list[str] = Field(min_length=1)


def ler_catalogo(caminho: Path) -> list[Fonte | Referencia]:
    fontes = TypeAdapter(list[Fonte | Referencia]).validate_json(caminho.read_bytes())
    if not fontes or len({fonte.chave for fonte in fontes}) != len(fontes):
        raise ValueError('O catálogo deve conter fontes com chaves distintas.')
    if len({fonte.doi for fonte in fontes}) != len(fontes):
        raise ValueError('Cada DOI deve aparecer uma única vez no catálogo.')
    return fontes


def normalizar_extracao(texto: str) -> str:
    texto = normalize('NFKC', texto).replace('\u00ad', '')
    # O hífen que quebra uma palavra entre linhas atrapalha a recuperação lexical.
    texto = re.sub(r'(?<=\w)[ \t]*-[ \t]*\n[ \t]*(?=\w)', '', texto)
    return ' '.join(texto.split())


def recortar_pagina(texto: str, recorte: Recorte) -> str:
    inicio = texto.index(recorte.inicio) if recorte.inicio else 0
    fim = texto.index(recorte.fim, inicio + len(recorte.inicio)) if recorte.fim else len(texto)
    return texto[inicio:fim].strip()


def dividir_texto(texto: str):
    palavras = texto.split()
    for inicio in range(0, len(palavras), 145):
        fim = inicio + 175
        yield ' '.join(palavras[inicio:fim])
        if fim >= len(palavras):
            break


def dois_da_capa(pdf: PdfReader) -> set[str]:
    # Os links editoriais preservam o DOI mesmo quando a extração separa suas letras.
    dois = set()
    for anotacao in pdf.pages[0].get('/Annots', []):
        acao = anotacao.get_object().get('/A', {})
        link = urlsplit(acao.get('/URI', ''))
        if link.hostname in {'doi.org', 'dx.doi.org'}:
            dois.add(link.path.lstrip('/'))
        elif link.hostname == 'crossmark.crossref.org':
            dois.update(parse_qs(link.query).get('doi', []))
    return dois


@lru_cache(maxsize=32)
def extrair_pdf(caminho: Path, assinatura: tuple[int, ...], digest: str, doi: str,
                recortes: tuple[Recorte, ...]) -> tuple[tuple[int, str], ...]:
    # A assinatura invalida o cache do processo. O hash liga os recortes à edição revisada.
    dados = caminho.read_bytes()
    if sha256(dados).hexdigest() != digest:
        raise ValueError('O SHA-256 difere da edição registrada no catálogo.')

    pdf = PdfReader(BytesIO(dados))
    if doi not in dois_da_capa(pdf):
        raise ValueError('O DOI do catálogo difere da primeira página do PDF.')
    trechos = []
    for recorte in recortes:
        try:
            pagina = pdf.pages[recorte.pagina - 1]
            texto = recortar_pagina(normalizar_extracao(pagina.extract_text() or ''), recorte)
        except (IndexError, ValueError) as erro:
            raise ValueError(f'Página {recorte.pagina} ou delimitadores do recorte ausentes.') from erro
        if len(texto.split()) < 20:
            raise ValueError(f'Página {recorte.pagina} sem texto suficiente no recorte.')
        trechos.extend((recorte.pagina, parte) for parte in dividir_texto(texto))

    return tuple(trechos)


def indexar_fonte(fonte: Fonte, pasta: Path) -> list[dict]:
    caminho = pasta / f'{fonte.chave}.pdf'
    arquivo = caminho.stat()
    assinatura = (arquivo.st_ino, arquivo.st_size, arquivo.st_mtime_ns, arquivo.st_ctime_ns)
    extraidos = extrair_pdf(caminho, assinatura, fonte.sha256, fonte.doi, fonte.recortes)
    metadados = fonte.metadados()
    trechos = []
    for pagina, texto in extraidos:
        # A posição no índice e a ordem das fontes não afetam a identidade da citação.
        resumo = sha256(texto.encode('utf-8')).hexdigest()[:12].upper()
        identificador = f'FLUIA-{fonte.chave.upper()}-P{pagina:03d}-{resumo}'
        trechos.append({
            'id': identificador, 'pagina': pagina, 'origem': 'trecho_pdf', 'texto': texto,
            'temas': fonte.temas, **metadados,
        })
    return trechos


def indexar_referencia(fonte: Referencia) -> dict:
    # A síntese autoral tem identidade própria e não aponta para uma página extraída.
    resumo = sha256(fonte.sintese.encode('utf-8')).hexdigest()[:12].upper()
    return {
        'id': f'FLUIA-{fonte.chave.upper()}-SINTESE-{resumo}',
        'pagina': None,
        'origem': 'sintese_bibliografica',
        'texto': fonte.sintese,
        'natureza': fonte.natureza,
        'papel': fonte.papel,
        'publicacao': fonte.publicacao,
        'paginas_publicacao': fonte.paginas_publicacao,
        'consultas': fonte.consultas,
        **fonte.metadados(),
    }


def carregar_base(catalogo: Path, tema: str | None = None) -> tuple[list[dict], dict[str, str]]:
    trechos, falhas = [], {}
    for fonte in ler_catalogo(catalogo):
        if tema is not None and tema not in fonte.temas:
            continue
        if isinstance(fonte, Referencia):
            trechos.append(indexar_referencia(fonte))
            continue
        try:
            trechos.extend(indexar_fonte(fonte, catalogo.parent))
        except (OSError, ValueError, PdfReadError) as erro:
            # Uma edição inválida perde todas as suas citações, preservando as outras fontes.
            falhas[fonte.chave] = str(erro)
    return trechos, falhas


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--catalogo', type=Path, default=CATALOGO)
    args = parser.parse_args()
    try:
        trechos, falhas = carregar_base(args.catalogo)
    except (OSError, ValueError) as erro:
        parser.error(f'Catálogo indisponível. {erro}')

    passagens = [trecho for trecho in trechos if trecho['origem'] == 'trecho_pdf']
    for doi in dict.fromkeys(trecho['doi'] for trecho in passagens):
        estudo = [trecho for trecho in passagens if trecho['doi'] == doi]
        paginas = ', '.join(str(pagina) for pagina in sorted({trecho['pagina'] for trecho in estudo}))
        print(f'{estudo[0]["fonte"]} · {doi} · páginas {paginas} · {len(estudo)} trechos')
    for trecho in trechos:
        if trecho['origem'] == 'sintese_bibliografica':
            print(f'{trecho["fonte"]} · {trecho["doi"]} · síntese bibliográfica')
    for fonte, erro in falhas.items():
        print(f'Fonte indisponível · {fonte} · {erro}')
    print(f'{len(passagens)} trechos extraídos dos PDFs locais.')
    return int(bool(falhas))


if __name__ == '__main__':
    raise SystemExit(main())
