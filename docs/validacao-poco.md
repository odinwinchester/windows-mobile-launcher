# Validação no POCO com Android 16

Registrar modelo, build Android e HyperOS, escala, modo de navegação, taxa de atualização, modo de energia e hash do APK. Ativar depuração USB apenas se a coleta de diagnóstico for desejada. Antes da sessão, identificar a Home anterior para poder revertê-la. Instalar somente a build de teste deste projeto, escolher **Usar como tela inicial** e confirmar a seleção no Android.

| Área | Passos | Resultado esperado |
|---|---|---|
| Início e A–Z | Deslizar para a esquerda a partir do interior da Home. Fazer o inverso a partir da lista. Repetir com gesto diagonal e iniciado na borda. Rolar a Home, filtrar um app com e sem acento, saltar por letra e abrir um app. | Página correta, rolagem vertical independente, borda reservada ao Android, pesquisa e abertura corretas. |
| Catálogo | Instalar e remover um app de teste já autorizado. Observar alterações na lista. | O catálogo é atualizado. Um tile já fixado pode manter a posição e indicar app indisponível ao ser acionado. |
| Edição | Fixar dois apps, mover com toque prolongado, redimensionar nos quatro tamanhos, testar colisões e agrupar por soltar sobre app. Renomear pasta, retirar um membro, mudar cor e escolher imagem. | Encaixe válido, sem sobreposição ou perda de tiles. Cor, imagem, arranjo e pasta persistem. |
| Restauração | Rolar, girar o dispositivo, sair para outro app, matar o processo com depuração e reiniciar o aparelho. | Layout preservado. Após recriação com estado disponível, restaurar página e rolagem. Após início fresco, abrir a Home. |
| People | Negar acesso, depois autorizar contatos com fotos. Observar mosaico de dois tamanhos e uma transição horizontal e vertical. Rolar para fora e voltar. | Placeholder na recusa. Círculos com fotos reais, movimento por faixa e desligamento fora da tela. |
| Photos | Escolher duas ou mais imagens de proporções diferentes. Esperar a troca, girar e repetir. Limpar a seleção. | Recorte proporcional, zoom e dissolução sem fundo intermediário abrupto. Exibe somente as imagens selecionadas. |
| Agenda e relógio | Criar compromissos de teste, incluindo um privado, e negar/conceder permissão. Acompanhar virada de minuto. Alterar fuso e voltar à Home. | Agenda usa eventos reais do aparelho, oculta título privado e calendário/relógio recompõem o horário. |
| Notificações | Enviar e dispensar notificações de teste de outro app. Testar conteúdo público, privado e agrupado. Revogar acesso. | Mudança do badge e do conteúdo sem mostrar título privado. Totais representam as notificações acessíveis. |
| Clima | Selecionar cidade conhecida. Acompanhar a primeira consulta. Desligar rede, aguardar vencimento ou abrir após a janela de atualização. Reativar a rede. Testar posição aproximada e recusa. | Temperatura e previsão reais, cache identificado e recuperação após retentativa. Seleção manual continua disponível. |
| Desempenho | Registrar 30 s de rolagem normal, 30 s com vários People/Photos e uma janela com tela apagada. Repetir nas mesmas condições. | Medir quadros perdidos, PSS, CPU, estabilidade, energia e trabalho fora da tela. Usar os valores para estabelecer o orçamento real. |

Para medições via ADB use `dumpsys gfxinfo com.odinwinchester.windowshome framestats`, `dumpsys meminfo com.odinwinchester.windowshome` e registros de falhas do Android. Perfetto pode verificar CPU e atividade de renderização. Comparar People e Photos com capturas contínuas da referência usando tamanho, sequência e timestamps. Os valores de referência das Missões 6 e 7.1 não definem sozinhos uma tolerância para o Lumia.

Ajustar o papel Home de volta ao launcher preferido após a sessão de teste. Os testes deste roteiro permanecem pendentes até execução real com registro.
