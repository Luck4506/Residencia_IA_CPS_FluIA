---
name: "FluIA — Hábitos Digitais Conscientes"
description: "Design system calmo, acolhedor e contemporâneo para o aplicativo Android FluIA, focado em clareza sobre hábitos digitais sem julgamento moral."
---

## Overview

O **FluIA** é um aplicativo Android acadêmico voltado à compreensão de hábitos digitais e ao uso consciente do smartphone por estudantes universitários e jovens adultos. A experiência visual adota um estilo **Minimalista Orgânico e Contemporâneo** inspirado no Material Design 3: superfícies claras em off-white acolhedor, verde-petróleo como cor principal para transmitir serenidade e foco, e lilás suave como cor secundária para reflexões, sugestões opcionais e nuances de contexto.

A interface evita qualquer estética de dashboard corporativo, gamificação punitiva ou julgamento moral (sem vermelho para excesso de uso, sem rankings, sem pontuações de saúde). Tudo é construído para oferecer leitura rápida, espaçamento generoso, ícones simples acompanhados de rótulos claros e total transparência sobre o modo de demonstração.

## Colors

A paleta parte de um **verde-petróleo** profundo (`#00514F` / `#0F6B68`) para ações principais, estados ativos e foco, combinado com um **lilás suave** (`#675687` / `#DAC5FE`) para sugestões do assistente, destaques secundários e reflexões. Os fundos seguem um off-white sereno (`#F0FCFA`) com cartões em branco puro (`#FFFFFF`) e contêineres tonais suaves (`#EBF6F4`, `#E5F0EF`).

- **Primary (`#00514F`):** Ações principais, aba ativa na navegação inferior, metas em andamento e controles primários.
- **Secondary (`#675687` / `#DAC5FE`):** Sugestões opcionais do assistente, chips de contexto e variações suaves sem tom de alerta.
- **Error (`#BA1A1A`):** Reservado exclusivamente para ações destrutivas irreversíveis (como confirmação de exclusão de dados), nunca para indicar tempo de uso acima da meta.

```yaml
colors:
  light:
    primary: "#00514F"
    on-primary: "#FFFFFF"
    primary-container: "#0F6B68"
    on-primary-container: "#9BE9E4"
    secondary: "#675687"
    on-secondary: "#FFFFFF"
    secondary-container: "#DAC5FE"
    on-secondary-container: "#604F80"
    tertiary: "#1B504D"
    on-tertiary: "#FFFFFF"
    tertiary-container: "#366865"
    on-tertiary-container: "#B1E5E1"
    error: "#BA1A1A"
    on-error: "#FFFFFF"
    error-container: "#FFDAD6"
    on-error-container: "#93000A"
    background: "#F0FCFA"
    on-background: "#131D1D"
    surface: "#F0FCFA"
    surface-dim: "#D1DCDB"
    surface-bright: "#F0FCFA"
    surface-container-lowest: "#FFFFFF"
    surface-container-low: "#EBF6F4"
    surface-container: "#E5F0EF"
    surface-container-high: "#DFEAE9"
    surface-container-highest: "#D9E5E3"
    on-surface: "#131D1D"
    surface-variant: "#DAE5E3"
    on-surface-variant: "#3F4948"
    outline: "#6F7978"
    outline-variant: "#BEC9C7"
    inverse-surface: "#283232"
    inverse-on-surface: "#E8F3F2"
    inverse-primary: "#87D4D0"
    shadow: "#000000"
    scrim: "#000000"
  dark:
    primary: "#87D4D0"
    on-primary: "#003735"
    primary-container: "#0F6B68"
    on-primary-container: "#9BE9E4"
    secondary: "#D2BDF6"
    on-secondary: "#382856"
    secondary-container: "#4F3E6E"
    on-secondary-container: "#C0ACE3"
    tertiary: "#9DD0CC"
    on-tertiary: "#003735"
    tertiary-container: "#366865"
    on-tertiary-container: "#B1E5E1"
    error: "#FFB4AB"
    on-error: "#690005"
    error-container: "#93000A"
    on-error-container: "#FFDAD6"
    background: "#0B1515"
    on-background: "#D9E5E3"
    surface: "#0B1515"
    surface-dim: "#0B1515"
    surface-bright: "#313B3A"
    surface-container-lowest: "#06100F"
    surface-container-low: "#131D1D"
    surface-container: "#172121"
    surface-container-high: "#222C2B"
    surface-container-highest: "#2C3736"
    on-surface: "#D9E5E3"
    surface-variant: "#3F4948"
    on-surface-variant: "#BEC9C7"
    outline: "#889392"
    outline-variant: "#3F4948"
    inverse-surface: "#D9E5E3"
    inverse-on-surface: "#283232"
    inverse-primary: "#0B6A67"
    shadow: "#000000"
    scrim: "#000000"
```

## Typography

A tipografia combina **Red Hat Display** para títulos e números de destaque com **Commissioner** para textos de apoio, rótulos e conversas, garantindo excelente legibilidade para acentuação do português brasileiro em telas móveis. **Spline Sans Mono** é reservada para durações numéricas tabulares quando necessário.

```yaml
typography:
  display-lg:
    fontFamily: "Red Hat Display"
    fontSize: 40px
    fontWeight: 700
    lineHeight: 48px
    letterSpacing: -0.5px
  display-lg-mobile:
    fontFamily: "Red Hat Display"
    fontSize: 32px
    fontWeight: 700
    lineHeight: 38px
    letterSpacing: -0.25px
  headline-lg:
    fontFamily: "Red Hat Display"
    fontSize: 28px
    fontWeight: 600
    lineHeight: 34px
    letterSpacing: -0.2px
  headline-md:
    fontFamily: "Red Hat Display"
    fontSize: 22px
    fontWeight: 600
    lineHeight: 28px
    letterSpacing: 0px
  title-lg:
    fontFamily: "Commissioner"
    fontSize: 18px
    fontWeight: 600
    lineHeight: 24px
    letterSpacing: 0px
  title-md:
    fontFamily: "Commissioner"
    fontSize: 16px
    fontWeight: 600
    lineHeight: 22px
    letterSpacing: 0.1px
  body-lg:
    fontFamily: "Commissioner"
    fontSize: 16px
    fontWeight: 400
    lineHeight: 24px
    letterSpacing: 0px
  body-md:
    fontFamily: "Commissioner"
    fontSize: 14px
    fontWeight: 400
    lineHeight: 20px
    letterSpacing: 0.1px
  label-lg:
    fontFamily: "Commissioner"
    fontSize: 14px
    fontWeight: 600
    lineHeight: 20px
    letterSpacing: 0.1px
  label-md:
    fontFamily: "Commissioner"
    fontSize: 12px
    fontWeight: 500
    lineHeight: 16px
    letterSpacing: 0.2px
  mono-md:
    fontFamily: "Spline Sans Mono"
    fontSize: 14px
    fontWeight: 500
    lineHeight: 20px
    letterSpacing: 0px
```

## Layout & Spacing

O aplicativo utiliza um **Fluid Grid** mobile-first (largura base `390px`), com margem lateral consistente de `20px` e ritmo baseado em múltiplos de `4px` e `8px`. Cartões e seções respiram com espaçamento de `16px` a `24px`, e todas as áreas de toque respeitam o mínimo de `48px` de altura. A navegação principal usa barra inferior fixa/sticky com 4 destinos (`Início`, `Hábitos`, `Metas`, `Assistente`), enquanto `Privacidade e configurações` fica acessível pelo cabeçalho superior.

```yaml
spacing:
  gutter-xs: 4px
  gutter-sm: 8px
  gutter-md: 16px
  gutter-lg: 24px
  gutter-xl: 32px
  section: 32px
  page-margin: 20px
```

## Elevation & Depth

A hierarquia visual usa **camadas tonais** (`surface` → `surface-container-low` → `surface-container-lowest`) combinadas com bordas sutis de `1px` em `outline-variant` quando necessário para separar cartões sobre o fundo off-white. Sombras são evitadas em cartões comuns e usadas de forma mínima apenas em barras de navegação ou diálogos modais.

## Shapes

Cantos arredondados suaves e orgânicos reforçam o tom acolhedor do produto. Cartões principais usam `rounded-lg` (`20px`) ou `rounded-md` (`16px`), botões primários e chips de escolha usam `rounded-full` (`9999px`) ou `rounded-md` (`16px`), e barras de gráficos usam extremidades arredondadas.

```yaml
rounded:
  sm: 8px
  DEFAULT: 12px
  md: 16px
  lg: 20px
  xl: 28px
  full: 9999px
```

## Motion & Micro-interaction

As transições são serenas e responsivas, sem animações decorativas ou loops contínuos. Mudanças de estado em botões e chips respondem em `120ms`, enquanto entradas de painéis e folhas modais desaceleram suavemente em `240ms`.

```yaml
motion:
  state-change:
    duration: 120ms
    delay: 0ms
    timingFunction: ease-out
  surface-enter:
    duration: 240ms
    delay: 0ms
    timingFunction: cubic-bezier(0.2, 0, 0, 1)
  surface-exit:
    duration: 160ms
    delay: 0ms
    timingFunction: cubic-bezier(0.3, 0, 1, 1)
```

## Voice & Content Strategy

- **Tom de voz:** Calmo, claro, respeitoso e não julgador em português brasileiro. Nunca usa termos clínicos, diagnósticos ou tom punitivo ("você falhou", "vício", "uso prejudicial"). Prefere observações neutras e convites abertos ("Hoje seu uso ficou acima da meta que você escolheu. Quer ajustar sua meta ou experimentar uma mudança?").
- **Capitalização:** Sentence case em títulos, botões e rótulos.
- **Transparência:** O indicador "Dados de demonstração" permanece discreto e visível nas telas com dados simulados. Fontes não verificadas são explicitamente marcadas como "Fonte ilustrativa — substituir por referência verificada".
- **Ações:** Verbos claros que descrevem o próximo passo ("Explorar demonstração", "Continuar com dados de exemplo", "Conversar sobre isso", "Ajustar meta").

## Components

Component implementations live as individual HTML sticker sheet files in
`components/`. Each file contains the canonical, styled HTML components with
`<!-- COMPONENT: name -->` comment markers. Read each file before use.

- **Alert** → `@components/alert.html` — `alert-info`
- **Button** → `@components/button.html` — `button-primary`, `button-icon`, `button-with-icon`
- **Card** → `@components/card.html` — `card-elevated`, `card-action`, `card-interactive`, `card-interactive-2`
- **Chip** → `@components/chip.html` — `chip-action`, `chip-input`, `chip-with-icon`
- **Input Field** → `@components/input-field.html` — `input-field-text`, `input-field-icon`
- **Tabs** → `@components/tabs.html` — `tabs-horizontal`, `tabs-with-icon`
