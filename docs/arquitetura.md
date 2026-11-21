# Arquitetura

| Responsabilidade | Componente | Decisão |
|---|---|---|
| Tela inicial e navegação | `LauncherActivity`, `Navigation` | Uma Home, uma lista de aplicativos e edição modal. Um gesto horizontal dominante muda de página. As bordas ficam disponíveis para o Android. |
| Grade e edição | `TileGrid`, editor da Activity | Posições em células, busca pelo encaixe mais próximo e proteção contra sobreposição. Arraste sobre app ou pasta agrupa quando compatível. Redimensionar preserva outros tiles. |
| Persistência | `TileCodec` e SharedPreferences privadas | Layout e última versão recuperável são gravados juntos. Um app removido mantém sua posição e fica marcado como indisponível ao ser aberto. |
| Lista de aplicativos | `AppDrawer`, `AppSearch` | Descoberta fora da thread de renderização. Usa LauncherApps e filtro de atividades iniciáveis, ordenação local, agrupamento alfabético, adaptação de perfis e lista reciclável. |
| Coordenação | `TileCoordinator`, `TileMotion`, `RenderPolicy` | Um scheduler da Home para quadros e fronteiras de minuto. Animações pausam fora da área visível e em segundo plano. Estado de navegação, rolagem, edição e tempo de movimento são mantidos na recriação da Activity. |
| Renderizadores | `TileFace`, `PortraitBoard` | Canvas compartilhado, componentes de texto e imagem, retratos circulares por linhas e colunas, dissolução cruzada com zoom, apresentação por tamanho e badges. |
| Dados locais | `TileData`, `TileNotificationListener` | Provedores do Android com consentimento e fallback. Seleções de foto usam o seletor de documentos e concessões por URI. Somente títulos públicos de notificações podem aparecer, além das contagens observadas. |
| Clima | `Weather`, `WeatherRules` | Open-Meteo via HTTPS. A escolha manual de cidade ou coordenadas dispensa permissão. O uso de posição aproximada exige consentimento explícito. Consulta em primeiro plano após configuração, janela de 30 minutos, retentativa em cinco minutos e cache local por posição. |
| Recursos | Cache de bitmaps, executor, visibilidade | Cache de 12 MiB, dimensionamento aproximado sob demanda e deduplicação de decodificação. Limpeza do cache em suspensão. O uso real de CPU e bateria fica para medição no POCO. |

```mermaid
flowchart LR
    A["Provedores autorizados"] --> B["Estado local dos tiles"]
    H["Grade e visibilidade"] --> C["Coordenador"]
    B --> C
    C --> R["Renderizador compartilhado"]
    H --> P["Persistência do arranjo"]
```

## Referências de pesquisa aplicadas

- Missão 3. A auditoria dos pacotes serviu para selecionar referências Mobile e manter a origem das conclusões.
- Missões 4 e 7. Início e lista lateral, gestos, edição, agrupamento e tamanhos iniciais. O 4×4 é uma opção inicial de Android observada no Launcher 10. O Lumia 950 documenta os tamanhos pequeno, médio e largo.
- Missões 5 e 6. Separação entre conteúdo, agendamento, aplicação de badges e composição. O Windows Mobile documenta até nove fotos exibidas no modelo Photos. As regras de atualização e contagem do Microsoft Phone permanecem separadas do Android.
- Missão 7.1. O protótipo usa 1.000 ms e intervalo de 8.000 ms para People. Para Photos, usa 2.000 ms de transição e um intervalo de projeto de 8.500 ms. Esses tempos descrevem o código deste projeto. A calibração Lumia deve usar captura medida.

## Privacidade e segurança

Contatos, imagens, agenda e notificações permanecem no aparelho. A API meteorológica recebe somente a posição escolhida ou arredondada. A posição aproximada é consultada sob demanda e o local selecionado é mantido para as consultas seguintes. O app deixa o painel e a autenticação a cargo do Android. Não há telemetria, conta, assinatura comercial ou serviços pagos. O endpoint gratuito Open-Meteo é usado para a avaliação não comercial e possui atribuição na interface.

[Open-Meteo](https://open-meteo.com/) · [Licenças e termos do Open-Meteo](https://open-meteo.com/en/terms)
