# Verificação da Missão 8

Esta matriz separa inspeção e testes JVM de resultados observados no Android. Os testes usam dados sintéticos quando verificam um modelo, uma regra de agenda ou uma resposta meteorológica. O APK inclui os provedores reais descritos na arquitetura.

| Área | Implementação | Verificação automática | Emulador e POCO |
|---|---|---|---|
| Home, lista A–Z e gestos | Home única, gesto lateral, pesquisa, salto de seção, abertura e eventos de pacotes | Direção e limiares do modelo de navegação, agrupamento e pesquisa com acentos | Pendente. Verificar gestos de borda e papel Home. |
| Grade e edição | Pin, arraste, encaixe, quatro tamanhos, cor, foto, pasta e remoção | Colisões, movimento, resize, preservação de IDs, agrupamento e saída de pasta | Pendente. Verificar arraste real, scroll e diálogos. |
| Persistência | JSON versionável local, validação de geometria, cópia de recuperação, estado da Activity | Round-trip, detecção de duplicatas, restauração de pasta | Pendente. Verificar reinício e mudança de orientação. |
| People | Contatos autorizados e mosaico em Canvas | Deslocamento independente de faixa, estados sem dados e política de visibilidade | Pendente. Verificar fotos reais, ritmo percebido e comportamento com poucos contatos. |
| Photos | Seletor do Android, até nove fotos, recorte, zoom e dissolução | Progresso e duração do motor compartilhado, casos sem conteúdo e visibilidade | Pendente. Verificar sequência visual, permissões de URI e atualização do provedor. |
| Calendário e relógio | Agenda autorizada, hora local, dia e mudanças de fuso | Prazos de minuto, datas em fusos distintos, validade de evento e fallback | Pendente. Verificar dados reais em dois estados de permissão. |
| Notificações e badges | Listener, contagens, filtro de títulos privados e atualizações de pacote/perfil | Fallback de disponibilidade e inspeção do manifesto | Pendente. Verificar conexão real, descarte, grupos e perfis. |
| Clima | Open-Meteo, previsão, localização opt-in, cache e retentativa | Contrato JSON, validade, falha e recuperação mantendo cache. Consulta HTTPS separada com coordenadas de São Paulo respondeu com os campos requeridos. | Pendente. Verificar integração na Home e transição offline/online. |
| Desempenho | Scheduler compartilhado, cache de imagens limitado, lista reciclável e execução em primeiro plano | Política de visibilidade, movimento reduzido e fase de animação | Pendente. Medir quadros, memória, CPU e bateria em dispositivo. |

## Compilação e empacotamento

- Gradle 8.13, Android Gradle Plugin 8.13.2, Kotlin 2.2.21, OpenJDK 21 e SDK e Build Tools 36.
- Tarefas de verificação `:app:assembleDebug`, `:app:testDebugUnitTest` e `:app:lintDebug`. Suíte JVM com 13 casos, cobrindo as regras discriminadas na matriz.
- Pacote `com.odinwinchester.windowshome`, versão 0.1.0, mínimo API 29 e alvo 36. APK único, sem bibliotecas nativas por ABI. A chave de depuração foi criada para o ambiente desta missão e ficou fora do repositório.
- O aplicativo é um build integrado para avaliação. Os testes JVM e o lint cobrem regras e empacotamento. Instalação, execução e aferição de desempenho permanecem pendentes.
- A instalação da primeira imagem Android 16 falhou por falta de espaço. A imagem oficial AOSP ATD 36 foi instalada, porém o próprio emulador recusou iniciar o AVD por falta de espaço. O host também não oferece suporte KVM. Nenhum aparelho estava disponível via ADB.

## Limitações conhecidas

- Os tempos, enquadramento e densidade não passaram por comparação visual no Lumia. A paleta e a composição são próprias. O clima usa atualização de conteúdo sem flip.
- O contador de notificações é uma projeção de notificações ativas acessíveis. A consulta direta de chamadas, SMS e outros estados privilegiados fica a cargo do Android.
- A troca de perfis depende da disponibilidade de LauncherApps. Os seletores e os provedores variam conforme o aparelho. A leitura de fotos é mantida por URIs autorizadas, que podem ser revogadas ou ficar indisponíveis.
- O clima consulta periodicamente durante o uso em primeiro plano. O cache anterior permanece visível quando uma atualização falha, e a tela mostra estado de dados em cache. Atualização permanente em segundo plano ficou fora da estratégia de energia deste build.
- A validação no POCO e a aprovação do proprietário continuam pendentes. O roteiro está em [Validação no POCO](validacao-poco.md).
