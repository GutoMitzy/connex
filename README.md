<p align="center"><img src="dist/branding/connex.png" width="640" alt="ConneX"></p>

# ConneX

Use no PC um controle Bluetooth que o Android reconheça como gamepad ou joystick. Os botões e eixos disponíveis dependem do modelo e do mapeamento que o Android fornece. O Android recebe os botões e analógicos e os envia por UDP ao receptor Windows na mesma rede. O jogo enxerga um controle Xbox 360 virtual.

**[Baixar o protótipo para Android e Windows](https://github.com/GutoMitzy/connex/releases/tag/v0.2.4-prototipo)**

## Como a transmissão funciona

O app Android usa Java e as APIs nativas `KeyEvent`, `MotionEvent` e `InputDevice`. A thread de rede envia imediatamente as mudanças e agrupa movimentos analógicos que ainda estejam na fila. Em repouso, o cliente repete o estado aproximadamente a cada 45 ms. Pacotes de 57 bytes incluem sessão, sequência, todos os botões e eixos e uma etiqueta HMAC-SHA-256 de 16 bytes. O identificador de sessão muda ao reconectar. Pacotes atrasados, inválidos ou de outro remetente são descartados.

O receptor aplica cada novo estado com `vgamepad`. Após 250 ms sem estado válido, ele neutraliza a saída na próxima verificação (intervalo de espera do socket de até 25 ms, sujeito ao agendamento do sistema). O heartbeat corrige o estado após uma perda isolada. O cliente mantém um estado em trânsito até receber confirmação e retransmite após perda. Uma interrupção prolongada reinicia a sessão pelo estado atual. A confirmação serve para indicar conectividade e medir RTT. O protótipo não promete uma latência fixa.

## Instalar no Windows

1. Use Windows 10 ou 11 **x64**. Baixe `ConneX-Windows.exe` e guarde em uma pasta. O executável já inclui Python e as bibliotecas.
2. Se o seu PC já usa ViGEmBus (por exemplo, com outro programa de controles virtuais), experimente abrir o receptor primeiro. Se a criação do Xbox virtual falhar, instale o **ViGEmBus Setup 1.22.0** pelo [repositório oficial do driver](https://github.com/nefarius/ViGEmBus/releases/tag/v1.22.0). Aceite a elevação do instalador e reinicie se ele pedir. O projeto do driver foi arquivado.
3. Abra `ConneX-Windows.exe`. A janela deve mostrar **Xbox 360 virtual · aguardando o celular**. A versão em desenvolvimento abre apenas a janela do receptor.
4. Se o Windows perguntar sobre acesso à rede, permita o receptor na **rede privada** em que vai jogar. Na versão em desenvolvimento, escolha a interface pelo nome (por exemplo, Ethernet ou Wi-Fi). O QR inclui o endereço do PC nessa interface.
5. Deixe o receptor aberto. Abra `joy.cpl` com **Win + R**. O controle Xbox deve aparecer mesmo antes de conectar o celular. Ao minimizar a janela, o receptor continua na bandeja do Windows. Clique no ícone para reabrir ou use **Sair** no menu dele.
6. Ao abrir o QR, a janela cresce conforme o espaço disponível. Use a barra de rolagem em telas pequenas. O receptor escuta somente no IPv4 selecionado e responde por ele. Ao trocar o IPv4, escute de novo no endereço novo. Durante o pareamento, o Android mostra o endereço de origem e o destino. O destino deve ser o endereço do PC. Se o painel mostrar **Datagramas 0**, nada chegou ao PC: use **Liberar a porta UDP no Firewall…** (cria uma regra de entrada UDP 28761 apenas para a rede local) e aguarde a confirmação da regra ativa. Se os datagramas continuarem em zero, informe a mensagem do Android e a do receptor no relato de diagnóstico. Se mostrar **recusados** iguais aos datagramas, a chave do app é diferente da do PC.

## Instalar no Android e jogar

1. Use **Android 8.0 ou superior**. Baixe `ConneX-Android.apk` da mesma prévia. Abra o APK, permita a instalação por essa fonte se solicitado e toque em **Instalar**. Você pode retirar essa permissão depois. O APK distribuído tem a depuração desativada. Cada build de protótipo usa uma chave de assinatura temporária. Para substituir uma versão anterior, pode ser necessário desinstalá-la e parear o app novamente.
2. Coloque o celular no Wi-Fi da mesma rede do PC. O PC também pode usar Ethernet. A comunicação do jogo é local.
3. Coloque o controle Bluetooth em modo de pareamento conforme as instruções do fabricante. No Android, abra **Configurações → Bluetooth → Parear novo dispositivo** e selecione o controle.
4. Abra o ConneX. Na versão em desenvolvimento (0.2.6), os botões e eixos podem ser conferidos no receptor Windows após o pareamento.
5. Marque **Exibir chave e QR para parear** no receptor. Na versão em desenvolvimento, toque em **Ler QR Code** no ConneX, aguarde o leitor do Google Play Services e aponte para o QR do PC. O primeiro uso pode exigir baixar o módulo de leitura. Em celulares sem Google Play Services ou na versão 0.2.1, use a câmera externa ou digite o **IPv4** e a **chave de 32 caracteres** no app. Toque em **Conectar**. O app lembra os dados para a próxima sessão.
6. Confira **Conectado · RTT … ms** no celular e os valores mudando no receptor. Em `joy.cpl → Propriedades → Testar`, confira novamente botões e eixos e depois abra o jogo. No emulador, selecione o dispositivo Xbox 360/XInput.
7. Na versão em desenvolvimento (0.2.6), permita as notificações ao conectar. A notificação da sessão permite voltar ao app ou **Encerrar conexão**. Ao minimizar ou bloquear, o serviço mantém a sessão UDP enquanto o Android permite; o controle é neutralizado ao perder o foco. Volte ao app para enviar novos comandos. Para jogar com o painel fisicamente apagado e o ConneX com foco, veja **Jogar com o painel do celular apagado**.

## Compilar ou executar pelo código-fonte

1. Abra `android/` no Android Studio com JDK 17 e SDK 35.
2. Conecte o celular por USB e clique em **Run**.
3. No PC, instale Python 3.11 x64 e execute `windows\Instalar.cmd`.
4. Abra `windows\Iniciar.cmd`. Para a saída Xbox, instale o ViGEmBus conforme as instruções acima.

## Jogar com o painel do celular apagado

O receptor pode usar o scrcpy para apagar fisicamente o painel enquanto o Android permanece desbloqueado e o ConneX continua recebendo os eventos do controle. O controle continua pareado ao celular e os comandos chegam ao PC pelo UDP do ConneX.

1. Instale o scrcpy no Windows com `winget install --exact --id Genymobile.scrcpy` e abra um novo terminal. Se usar o ZIP oficial, coloque `Tela-apagada.cmd` ao lado de `scrcpy.exe`.
2. Autorize o PC nas opções de desenvolvedor do Android. Por USB, ative **Depuração USB**, conecte um cabo de dados e confirme a autorização. Para jogar sem cabo no Android 11 ou superior, ative **Depuração sem fio** na mesma rede e escolha **Parear dispositivo com código**. No PC, execute `adb pair IP:PORTA_DE_PAREAMENTO` e digite o código. Se o celular ainda não aparecer em `adb devices`, use `adb connect IP:PORTA_DE_CONEXAO` com a porta da tela principal de depuração sem fio. Deixe um único dispositivo listado como `device`.
3. Desbloqueie o telefone, abra o ConneX, toque em **Conectar** e confirme que os botões chegam ao receptor. No Windows, abra `windows\Tela-apagada.cmd`. O painel deve apagar. Mantenha o ConneX em primeiro plano e a sessão do scrcpy aberta. Você pode minimizar a janela do scrcpy.
4. Para conferir a captura, abra `joy.cpl` → controle Xbox → **Propriedades** → **Testar**. Com o painel apagado, aperte e solte um botão várias vezes e mova os dois analógicos. O contador de pacotes sozinho também avança em repouso e não comprova a captura. Ao terminar, use o botão de energia para reacender o painel e feche o scrcpy.

O botão físico de bloqueio e a troca de aplicativo podem interromper a captura dos comandos. O script requer uma conexão de depuração autorizada enquanto estiver em uso.

[Controle do painel pelo scrcpy](https://github.com/Genymobile/scrcpy/blob/master/doc/device.md#turn-screen-off) · [Pareamento ADB por Wi-Fi](https://developer.android.com/tools/adb#wireless-android11-command-line)

## Relatar um problema

[Abra um relato no GitHub](https://github.com/GutoMitzy/connex/issues/new?template=problema.yml). Informe em qual etapa o sinal para: diagnóstico no celular, confirmação UDP no PC ou controle virtual no jogo. Mantenha a porta UDP restrita à rede privada. Se já compartilhou o QR, feche o receptor, renomeie `%LOCALAPPDATA%\ConneX\pairing.key` e pareie novamente.
O botão de firewall também desativa bloqueios locais de entrada UDP associados ao caminho exato de `ConneX-Windows.exe` que abrangem a porta do receptor. O Windows pede confirmação pelo UAC.

## Movimento do controle no emulador (em desenvolvimento)

No Android 12 ou superior, conecte o ConneX e pressione um botão do controle Bluetooth. O app consulta os sensores que o Android expõe para esse controle. A notificação informa se encontrou giroscópio, acelerômetro ou nenhum sensor. A disponibilidade depende do controle, do modo de pareamento e do driver do aparelho. O app não usa o movimento do telefone.

No PC, mantenha o receptor aberto. Nas configurações de movimento do emulador, selecione a fonte **DSU/Cemuhook**, servidor **127.0.0.1**, porta **26760**, primeiro controle (slot 0). Mantenha XInput para botões e analógicos. Se outro servidor já ocupar a porta, o ConneX indica o conflito e os botões continuam funcionando. Para verificar o movimento, incline o controle no teste de movimento do emulador. A tela joy.cpl verifica apenas a entrada Xbox.
