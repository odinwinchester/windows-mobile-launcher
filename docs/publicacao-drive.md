# Publicação pelo Google Drive

A compilação privada produz `Limiar.apk` e `verification.json` no artefato
`Limiar-Release-Privada`. A publicação consome esse artefato após aprovação no
POCO e autorização expressa do proprietário.

## Autorização

Use um cliente OAuth dedicado à Drive API com o escopo
`https://www.googleapis.com/auth/drive.file`. O conector Google Drive da
sessão Codex auxilia a inspeção, mas suas credenciais pertencem à sessão.
O runner usa um token renovável próprio. A conta proprietária precisa
autorizar ao cliente o acesso à pasta de distribuição. Verifique essa
visibilidade antes do primeiro envio. Se o cliente não enxergar a pasta,
selecione-a pelo Google Picker com o mesmo projeto OAuth. Mantenha a pasta
privada.

Crie o ambiente GitHub `drive-publishing`, permitido apenas para a branch
`development/limiar-reconstrucao-metro`. Cadastre como secrets do ambiente
`LIMIAR_DRIVE_CLIENT_ID`, `LIMIAR_DRIVE_CLIENT_SECRET` e
`LIMIAR_DRIVE_REFRESH_TOKEN`. Preserve o ambiente `android-signing` para a
chave de assinatura. Para consentimento pelo navegador, use um cliente web
dedicado com redirect URI `https://developers.google.com/oauthplayground` e
habilite **Use your own OAuth credentials** no OAuth Playground. O status
Testing do consentimento externo expira o refresh token após sete dias para
o escopo Drive. Configure o status adequado antes de depender do token.

## Execução

Rode **Limiar — Publicar no Google Drive** na branch de desenvolvimento com
o ID da execução original, o SHA-256 exato do APK aprovado e as novidades
públicas. O campo de confirmação exige `PUBLICAR_LIMIAR_NO_DRIVE`. O workflow
confere origem, versão, assinatura e integridade antes de obter o token
Google. O upload inicial usa os IDs reservados e os seguintes atualizam o
conteúdo no mesmo ID. O fluxo valida o APK pelo link anônimo antes de
atualizar o manifesto. Acesso público por link é concedido individualmente
aos dois arquivos.

Durante a troca, o cliente pode encontrar o manifesto anterior e o APK
novo. O verificador de integridade impede instalar um arquivo divergente.
Uma falha interrompe a execução antes de avançar para o passo seguinte.
Após corrigir a causa, execute novamente com a mesma compilação e hash.
A retenção do artefato original é de 14 dias. Preserve uma cópia privada do
APK aprovado para recuperação e publique dentro da janela do artefato.
