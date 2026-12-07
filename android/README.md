# Rufus Mobile (Android)

App Android nativo (Kotlin + Jetpack Compose) para preparar unidades USB a partir de imagens de disco, com fluxo inspirado no Rufus e interface pensada para celular.

> **Projeto comunitário independente. Não é uma versão oficial do Rufus.**
>
> O Rufus para Windows/Linux é um projeto separado, licenciado sob GPLv3. Este diretório contém uma implementação Android nova/independente criada neste repositório; antes de redistribuir código derivado do Rufus, verifique as condições da GPLv3 e preserve os avisos de licença aplicáveis.

## Estado deste workspace

O prompt de implementação solicitou preservar o "Rufus desktop" na raiz e evoluir uma "primeira base Android" em `android/`. No momento desta implementação, o workspace `/home/sanehyuke/Rufus Mobile` estava vazio (sem código desktop, sem `android/` pré-existente e sem repositório Git inicializado). Por isso, esta base Android foi criada do zero em `android/`, sem apagar nada.

## Funcionalidades implementadas

- **Seleção de imagem (SAF):** seleção via Storage Access Framework (`OpenDocument`), leitura de nome/tamanho por metadados/descriptor, tentativa de permissão persistente de URI.
- **Validação de imagem:** detecção por assinatura ISO9660 e por assinatura MBR/uso de extensão como pista; não confia apenas na extensão. Mostra tipo detectado, tamanho e avisos.
- **SHA-256:** cálculo sob demanda com progresso (bytes lidos), exibição e cópia do hash.
- **Unidade USB (USB Host/OTG):** enumeração de dispositivos USB mass storage (classe 8), solicitação de permissão em tempo de execução, exibição de modelo/VID:PID/capacidade/conexão/permissão.
- **Capacidade do dispositivo:** leitura por SCSI `READ CAPACITY (10)` após permissão.
- **Gravação bruta (DD):** escrita byte a byte da imagem para a unidade USB via USB Mass Storage Bulk-Only Transport + SCSI (`WRITE(10)`), em blocos, com progresso real.
- **Verificação pós-gravação:** leitura (`READ(10)`) e comparação com a imagem (opcional, ativada por padrão).
- **Processo em segundo plano:** `ForegroundService` (tipo `connectedDevice`) com notificação de progresso e ação de cancelamento.
- **Confirmação explícita:** antes de gravar, mostra dispositivo/capacidade/imagem e exige confirmação manual. Nada é gravado automaticamente ao conectar USB.
- **Histórico local opcional:** salva nome/tamanho/hash/resultado localmente (DataStore/Preferences), sem rede.
- **Ajustes:** alternar histórico local e verificação pós-gravação; tela com limitações e aviso de licença.
- **UI:** 3 abas funcionais (Criar, Imagens, Ajustes), tema claro/escuro, pt-BR, layout responsivo.

## Formatos realmente suportados

| Formato | Status | Observação |
|---|---|---|
| ISO híbrida / imagem ISO gravável em modo bruto | Suportado (DD) | A imagem é gravada byte a byte. Funciona melhor com ISOs híbridas projetadas para boot por DD. |
| IMG / RAW / DD | Suportado (DD) | Gravação bruta de imagem de disco. |
| ISO do Windows | **Apenas DD com aviso** | O app detecta marcadores comuns do Windows e avisa. Modos especiais (particionamento, NTFS, UEFI:NTFS, WIM split etc.) **não estão implementados**. O app não declara a unidade como inicializável para esse caso. |
| Outros formatos | Não suportado | Bloqueados para evitar gravação insegura. |

## Requisitos

- Android 8.0+ (minSdk 26).
- Aparelho com suporte a **USB Host/OTG**.
- Adaptador OTG/cabo compatível.
- Pendrive/dispositivo USB compatível com USB Mass Storage (classe 8, Bulk-Only, SCSI).
- Permissão USB concedida pelo usuário no momento do uso.

## Limitações conhecidas

- **Sem root**: o app usa a API USB Host pública do Android.
- **Compatibilidade varia**: alguns celulares/adaptadores/controladores USB não suportam OTG/mass storage adequadamente.
- **Não formata/particiona**: modo DD apenas. Não cria layout especial para Windows.
- **Windows ISO**: pode não inicializar quando gravado em DD puro dependendo do firmware/cenário. O app avisa e não promete boot.
- **Capacidade desconhecida**: a gravação é bloqueada se a capacidade não puder ser lida com segurança.
- **Cancelamento**: interrompe o processo, mas a unidade pode ficar parcialmente gravada; grave novamente se necessário.
- **Sem download de ISOs**: o app não busca imagens na internet.
- **Sem telemetria/rede**: não envia imagens nem dados.
- **Sem teste destrutivo automatizado**: testes unitários cobrem lógica pura; escrita real em USB deve ser validada manualmente em hardware descartável.

## Build

### Pré-requisitos

- JDK 17
- Android SDK com:
  - `platforms;android-35`
  - `build-tools;35.0.0`
  - `platform-tools`
- Gradle 8.9+ (ou wrapper, se adicionado)

### Comandos locais

```bash
cd android
gradle :app:testDebugUnitTest
gradle :app:lintDebug
gradle :app:assembleDebug
```

APK debug: `android/app/build/outputs/apk/debug/app-debug.apk`

> O APK de debug é para revisão/testes. Não é artefato de distribuição assinado para produção.

## CI (GitHub Actions)

Workflow: `.github/workflows/android-ci.yml`

- Dispara em `pull_request` e `push` para `main/master` quando há mudanças em `android/**` (ou manualmente).
- Usa JDK 17 fixo, Gradle 8.9 e SDK Android 35.
- Executa testes unitários, lint debug e monta APK debug.
- Publica o APK debug como artefato com nome contendo versão e commit.
- Não expõe segredos.

## Release (GitHub Actions)

Workflow: `.github/workflows/android-release.yml`

- Dispara **somente** por tag `android-vX.Y.Z`.
- Valida que a tag corresponde ao `versionName`/`versionCode` em `android/app/build.gradle.kts`.
- Usa secrets de assinatura (não commitar keystore):
  - `ANDROID_KEYSTORE_BASE64`
  - `ANDROID_KEYSTORE_PASSWORD`
  - `ANDROID_KEY_ALIAS`
  - `ANDROID_KEY_PASSWORD`
- Se a assinatura estiver configurada: gera APK release assinado, checksum SHA-256 e publica GitHub Release.
- Se a assinatura **não** estiver configurada: gera APK release **não assinado** apenas como artefato de inspeção (nomeado `UNSIGNED-NOT-FOR-DISTRIBUTION`), emite aviso claro e **não** publica GitHub Release. Esse artefato não é pronto para distribuição.

### Como publicar uma release (com autorização do mantenedor)

1. Atualize `versionCode`/`versionName` em `android/app/build.gradle.kts`.
2. Faça merge das mudanças na branch principal.
3. Configure os secrets de assinatura no GitHub (Settings > Secrets and variables > Actions).
4. Crie a tag localmente: `git tag android-v1.0.0`
5. Envie a tag: `git push origin android-v1.0.0`
6. Revise o workflow "Android Release" e a Release gerada.

### Como retirar uma release

- Remova a Release no GitHub UI e, se necessário, delete a tag:

```bash
git push --delete origin android-vX.Y.Z
git tag -d android-vX.Y.Z
```

## Segurança

- Não grava automaticamente ao conectar USB.
- Não apaga unidade sem confirmação explícita.
- Não usa root.
- Não baixa ISOs de fontes não oficiais.
- Não contorna licenças/proteções de sistemas operacionais.

## Licença

Consulte o repositório de origem para os avisos de licença aplicáveis. O Rufus desktop é GPLv3; este código Android foi implementado de forma independente neste workspace e deve ser distribuído com atenção à compatibilidade/licenciamento.
