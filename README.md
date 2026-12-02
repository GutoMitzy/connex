# ConneX

Use no PC um controle Bluetooth que o Android reconheça como gamepad ou joystick. Os botões e eixos disponíveis dependem do modelo e do mapeamento que o Android fornece. O Android recebe os botões e analógicos e os envia por UDP ao receptor Windows na mesma rede. O jogo enxerga um controle Xbox 360 virtual.

**[Baixar o protótipo para Android e Windows](https://github.com/GutoMitzy/connex/releases/tag/v0.1.1-prototipo)**

## Instalar no Windows

1. Use Windows 10 ou 11 **x64**. Baixe `ConneX-Windows.exe` e guarde em uma pasta. O executável já inclui Python e as bibliotecas.
2. Se o seu PC já usa ViGEmBus (por exemplo, com outro programa de controles virtuais), experimente abrir o receptor primeiro. Se a criação do Xbox virtual falhar, instale o **ViGEmBus Setup 1.22.0** pelo [repositório oficial do driver](https://github.com/nefarius/ViGEmBus/releases/tag/v1.22.0). Aceite a elevação do instalador e reinicie se ele pedir. O projeto do driver foi arquivado.
3. Abra `ConneX-Windows.exe`. A janela deve mostrar **Xbox 360 virtual · aguardando o celular**. O terminal pertence ao receptor e pode ficar minimizado.
4. Se o Windows perguntar sobre acesso à rede, permita o receptor na **rede privada** em que vai jogar. Selecione o IPv4 da interface conectada ao roteador. Em caso de dúvida, rode `ipconfig` e procure o IPv4 do Wi-Fi ou da Ethernet que tem gateway padrão.
5. Deixe o receptor aberto. Abra `joy.cpl` com **Win + R**. O controle Xbox deve aparecer mesmo antes de conectar o celular.

## Instalar no Android e jogar

1. Use **Android 8.0 ou superior**. Baixe `ConneX-Android.apk` da mesma prévia. Abra o APK, permita a instalação por essa fonte se solicitado e toque em **Instalar**. Você pode retirar essa permissão depois. O APK distribuído tem a depuração desativada. Cada build de protótipo usa uma chave de assinatura temporária. Para substituir uma versão anterior, pode ser necessário desinstalá-la e parear o app novamente.
2. Coloque o celular no Wi-Fi da mesma rede do PC. O PC também pode usar Ethernet. A comunicação do jogo é local.
3. Coloque o controle Bluetooth em modo de pareamento conforme as instruções do fabricante. No Android, abra **Configurações → Bluetooth → Parear novo dispositivo** e selecione o controle.
4. Abra o **ConneX** e pressione um botão. A seção de diagnóstico deve exibir o nome do dispositivo. Teste os botões, o direcional, os analógicos e os gatilhos disponíveis no seu controle. Você já consegue testar essa parte com o receptor fechado.
5. Marque **Exibir chave e QR para parear** no receptor. Use um leitor de QR de sua confiança, pois a imagem contém a chave. Leia o QR do PC com a câmera ou leitor do Android e escolha abrir no ConneX. Se sua câmera só aceitar links de sites, digite o **IPv4** e a **chave de 32 caracteres** no app. Toque em **Conectar**. O app lembra os dados para a próxima sessão.
6. Confira **Conectado · RTT … ms** no celular e os valores mudando no receptor. Em `joy.cpl → Propriedades → Testar`, confira novamente botões e eixos e depois abra o jogo. No emulador, selecione o dispositivo Xbox 360/XInput.
7. Mantenha o ConneX em primeiro plano. A tela fica ligada durante o uso. Ao trocar de app ou bloquear o celular, a transmissão é encerrada. Ao voltar, toque em **Conectar** novamente.

## Compilar ou executar pelo código-fonte

- **Android Studio:** abra a pasta `android`, use o JDK 17 e instale a plataforma Android SDK 35 e Build Tools 34.0.0. Aguarde a sincronização. Conecte o telefone com depuração USB, autorize o PC e clique em **Run**. Para gerar o APK pelo PowerShell, entre em `android` e rode `.\gradlew.bat assembleDebug`. O resultado fica em `app\build\outputs\apk\debug\app-debug.apk`. Com o SDK Platform Tools, `adb install -r app\build\outputs\apk\debug\app-debug.apk` instala no aparelho autorizado.
- **Windows:** instale Python **3.11 x64** com Tcl/Tk e Python Launcher. Execute `windows\Instalar.cmd` uma vez e `windows\Iniciar.cmd` para jogar. O instalador cria uma venv dentro do projeto. O ViGEmBus é instalado separadamente. Para testar a interface sem criar um Xbox virtual, use `windows\Iniciar.cmd --diagnostico`.
- **Binários do CI:** a automação compila o APK, verifica sua assinatura, empacota o EXE e verifica que carrega a DLL do ViGEmClient, o módulo de QR e o Tk. Cada execução bem-sucedida disponibiliza os dois pacotes na seção **Artifacts**. Os binários da prévia publicada estão no link no topo.

## Rede e diagnóstico

| Sintoma | O que conferir |
| --- | --- |
| Android sem nome do controle ou eixos | Confira o pareamento no Bluetooth, mantenha o app visível e pressione um botão. Teste primeiro os valores na tela do celular. Alguns controles compatíveis usam outro layout. |
| App procurando o receptor | Confira IP, chave, IPv4 correto no QR, firewall do receptor e porta **UDP 28761**. Redes de convidados, VPN e isolamento entre clientes podem impedir a conexão mesmo no mesmo roteador. |
| Receptor recebe, mas o jogo não responde | Confira se ele está no modo Xbox, valide em `joy.cpl`, selecione XInput no jogo e teste abrindo o jogo depois do receptor. |
| Botão inferior aciona a letra inesperada | Observe o nome Xbox no app, alterne a troca de pares e solte e pressione de novo. |
| Atraso ou travadas | Comece com PC por Ethernet e celular em Wi-Fi 5 GHz com bom sinal. Observe RTT e lacunas de sequência. Teste com a rede ociosa e depois sob carga. |
| Porta em uso | Feche outra instância do receptor ou o processo que ocupa a UDP 28761. |
| Precisa renovar a chave | Feche o receptor, renomeie `%LOCALAPPDATA%\ConneX\pairing.key`, reabra e pareie de novo. A chave e o QR dão acesso aos inputs na rede local. |

## Como a transmissão funciona

O app Android usa Java e as APIs nativas `KeyEvent`, `MotionEvent` e `InputDevice`. A thread de rede envia imediatamente as mudanças e agrupa movimentos analógicos que ainda estejam na fila. Em repouso, o cliente repete o estado aproximadamente a cada 45 ms. Pacotes de 57 bytes incluem sessão, sequência, todos os botões e eixos e uma etiqueta HMAC-SHA-256 de 16 bytes. O identificador de sessão muda ao reconectar. Pacotes atrasados, inválidos ou de outro remetente são descartados.

O receptor aplica cada novo estado com `vgamepad`. Após 250 ms sem estado válido, ele neutraliza a saída na próxima verificação (intervalo de espera do socket de até 25 ms, sujeito ao agendamento do sistema). O heartbeat corrige o estado após uma perda isolada. Um toque cujo pressionamento inteiro se perca na rede ainda pode passar despercebido. A confirmação serve para indicar conectividade e medir RTT. O protótipo não promete uma latência fixa.

**Estrutura:** `android/` contém o app e o Gradle Wrapper, `receiver/` contém o receptor e o simulador, `windows/` contém o lançador e a instalação local, e `tests/` contém os testes de protocolo e interoperabilidade.
