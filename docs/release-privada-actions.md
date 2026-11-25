# Compilação Release privada pelo GitHub Actions

O workflow manual **Limiar — Compilar Release privada** aceita exclusivamente a branch de desenvolvimento no repositório privado. O primeiro job roda testes e lint sem receber a assinatura. O segundo usa o ambiente android-signing, confere o certificado da chave restaurada antes de assinar e verifica pacote, versão, alinhamento e certificado do APK. Só o APK de teste e o relatório de verificação são anexados. Nenhum passo escreve no Drive ou cria uma GitHub Release.

## Pré-requisitos para o proprietário

- Confirmar que o SHA-256 de certificate.sha256 produzido na geração coincide com o valor público mostrado no sumário de Verificar recuperação da chave e na variável LIMIAR_SIGNING_CERT_SHA256.
- Reservar os dois IDs do Drive e cadastrá-los como **variáveis do environment android-signing**, com os nomes LIMIAR_UPDATE_APK_ID e LIMIAR_UPDATE_METADATA_ID. Não inserir tokens OAuth nessas variáveis.
- Após autorização da primeira compilação, rodar o workflow na branch de desenvolvimento com LIMIAR_RELEASE_PRIVADA. Baixar o artefato privado para validar no POCO antes de publicar qualquer arquivo no Drive.

## Branch padrão

O GitHub exige que um workflow manual esteja na branch padrão para receber workflow_dispatch, ainda que se escolha outra branch para a execução. Como main não contém estes workflows, restaurá-la como padrão neste momento compromete as execuções pelo navegador. Mantenha a configuração temporária enquanto houver dependência dos workflows manuais. Um retorno que preserve o fluxo exige uma decisão posterior, como incluir em main versões revisadas dos workflows necessários, com autorização explícita, mantendo os jobs e o acesso aos secrets restritos à branch de desenvolvimento. O atualizador instalado no APK consulta o Drive por ID e independe da branch padrão. Despachar o workflow por API tem o mesmo requisito de registro na branch padrão.

[Execução manual no GitHub](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/manually-run-a-workflow) · [Configuração e distribuição da beta](beta-oficial.md)
