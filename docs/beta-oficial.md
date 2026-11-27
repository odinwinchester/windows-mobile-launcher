# Assinatura e canal de atualização do Limiar

A primeira beta aprovada é **0.2.0-beta.1**, código **2**. O C2 e a compilação Debug de migração continuam no código **1**. O canal mantém `com.odinwinchester.windowshome`.

## Chave oficial e transferência do Debug

Confirme com o proprietário se já existe uma chave Release exclusiva do Limiar. Consulte os nomes dos secrets na página **Settings → Secrets and variables → Actions** do repositório privado. A integração usada no laboratório não tinha acesso a essa lista. Reaproveite a chave oficial se ela já existir.

Caso a chave ainda não exista, gere-a no computador do proprietário, com acesso exclusivo e cópia de segurança criptografada. O comando solicita a senha localmente, fora do histórico de comandos.

```bash
umask 077
keytool -genkeypair -storetype PKCS12 -keystore ./limiar-release.p12 \
  -alias limiar-release -keyalg RSA -keysize 3072 -validity 10000
keytool -list -v -keystore ./limiar-release.p12 -alias limiar-release
```

Guarde o arquivo e a senha fora do Git, do Drive de distribuição, do chat e dos APKs. Registre o SHA-256 do certificado para conferência futura. Configure no ambiente de compilação `LIMIAR_KEYSTORE_PATH`, `LIMIAR_KEY_ALIAS`, `LIMIAR_STORE_PASSWORD` e `LIMIAR_KEY_PASSWORD`. Para PKCS12 gerado pelo procedimento acima, use a mesma senha nas duas variáveis. Use uma linha de leitura silenciosa, um cofre local ou secrets privados. Evite logs de depuração do Gradle e limpe o ambiente após a compilação. A tarefa de empacotamento Release exige a configuração oficial e os dois IDs distintos do canal.

O C2 foi assinado com chave Debug. Uma primeira Release com chave diferente precisa de instalação limpa. Não desinstale o C2 antes de validar a cópia. Instale primeiro uma compilação **Debug de migração**, de código 1, com o mesmo certificado Debug. Abra **Configurações do Limiar → Cópia das personalizações → Exportar**, salve o JSON em armazenamento fora do app e confirme que ele foi gravado. Depois de instalar a Release, use **Importar**. A cópia inclui tiles, pastas, coordenadas, tamanhos, cores, opacidade e estilos de ícones. Widgets, imagens, vínculos de acesso a fotos, posição meteorológica e permissões do sistema exigem nova configuração. Não envie o JSON ao canal de distribuição: ele pode conter a lista de aplicativos fixados. Atualizações entre APKs oficiais compatíveis preservam os dados instalados e dispensam a migração.

## IDs estáveis e publicação pelo Drive

A pasta preparada é [Limiar — Distribuição Beta](https://drive.google.com/drive/folders/1Sx7-AKqgmN9C9CKFf2Mmy1eVULr-U8en). Nesta fase, ela está vazia. Reserve os IDs **sem criar arquivos** antes de compilar, usando OAuth Desktop com o escopo `https://www.googleapis.com/auth/drive.file` e a conta do proprietário.

1. No projeto do Google Cloud usado para a publicação, habilite a Drive API e configure a tela de consentimento. Crie um cliente OAuth de aplicativo para computador. Autorize no navegador local com a conta proprietária. Mantenha o arquivo OAuth e o token fora do Git e do APK. Use Google Picker para autorizar a pasta à aplicação se o escopo `drive.file` ainda não a enxergar.
2. Com o token autorizado, chame `GET https://www.googleapis.com/drive/v3/files/generateIds?count=2&space=drive`. Reserve o primeiro ID para `Limiar.apk` e o segundo para `update.json`. Configure `LIMIAR_UPDATE_APK_ID` e `LIMIAR_UPDATE_METADATA_ID` na compilação. Esses IDs são identificadores públicos, sem credenciais.
3. Depois da aprovação da numeração, execute `./gradlew :app:testDebugUnitTest :app:lintRelease :app:assembleRelease` com a configuração oficial. Confira `apksigner verify --print-certs`, a identidade e versão via `aapt dump badging`, o tamanho e SHA-256. Entregue primeiro o APK ao proprietário para teste físico privado. Mantenha a cópia aprovada e seu hash.
4. Após aprovação física e autorização de publicação, envie primeiro o APK à pasta. Na primeira vez use `files.create` com o ID pré-gerado, nome `Limiar.apk`, parent da pasta e MIME `application/vnd.android.package-archive`. Nas próximas use `PATCH https://www.googleapis.com/upload/drive/v3/files/{ID}?uploadType=media`. Confira tamanho, identidade e SHA-256 baixando o conteúdo. Conceda leitura `anyone/reader` apenas a esse arquivo e confirme o download sem sessão Google pelo link de download.
5. Somente depois, publique `update.json` da mesma forma, usando seu próprio ID e MIME `application/json`. O JSON precisa conter `applicationId`, `versionCode` inteiro crescente, `versionName`, `size` inteiro em bytes e `sha256` em minúsculas. O campo opcional `notes` contém o texto das novidades (até 2.000 caracteres exibidos). Disponibilize leitura desse arquivo, baixe sem autenticação e confirme que a versão e o sha conferem. Faça uma publicação por vez. Nas atualizações, use IDs atuais e revise o APK antes de trocar os metadados.
6. A partir de uma versão oficial inferior, teste **Pesquisar atualizações**, o aviso ao retornar à Home e a instalação confirmada pelo Android. Verifique que os dados permanecem. Entre as duas escritas no Drive, um cliente pode receber o APK novo e o JSON antigo. Ele rejeita os bytes divergentes e faz uma consulta adicional. Se a versão ou o hash publicados mudarem, uma nova seleção do usuário será necessária. Limites, telas de aviso ou alteração no formato de download do Drive podem interromper o transporte e devem ser verificados antes do lançamento.

[Reservar IDs](https://developers.google.com/workspace/drive/api/reference/rest/v3/files/generateIds) · [Uploads e substituição de conteúdo](https://developers.google.com/workspace/drive/api/guides/manage-uploads) · [Permissões de compartilhamento](https://developers.google.com/workspace/drive/api/guides/manage-sharing)

## Proteção e concessões da beta

A Release mantém R8 desabilitado nesta etapa. O Android sustenta a integridade pelo certificado e pelo instalador. O canal exige versão superior e verifica tamanho, SHA-256, pacote, versão e certificado antes de apresentar o instalador. R8 pode reduzir e dificultar leitura de nomes e estruturas, mas a lógica executada e as cadeias usadas pelo aplicativo continuam passíveis de inspeção. Quando for avaliado, preservar regras de manifesto, recursos, termos de licenças e os arquivos de mapeamento de forma privada. Testar uma atualização real e os motores do C2 antes de habilitar a minificação.

A avaliação precisa permanecer **não comercial**, sem anúncios, assinaturas ou uso promocional incompatível com o acesso gratuito ao Open-Meteo. A distribuição da beta exige aprovação do proprietário. O acesso gratuito não garante disponibilidade e continua sujeito aos limites. Os dados são Open-Meteo, CC BY 4.0, com temperaturas arredondadas pelo aplicativo. [Termos do Open-Meteo](https://open-meteo.com/en/terms)
