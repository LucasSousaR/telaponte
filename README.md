# TelaPonte

Transmite a tela do tablet para um celular pelo Wi-Fi (H.264 por TCP, porta 5000). O celular fica ligado a um monitor portátil, como o Beltdow AC1063. Não usa Google Cast nem Miracast.

## Build
    JAVA_HOME=~/.jdks/jdk-21.0.13.1+2 ./gradlew assembleDebug
    adb install app/build/outputs/apk/debug/app-debug.apk   # instale no tablet E no celular

## Uso
1. Ligue o celular ao monitor (USB-C com DisplayPort/HDMI) e deixe os dois aparelhos na mesma rede Wi-Fi.
2. No celular, toque em **Receber**. O IP aparece na tela.
3. No tablet, digite esse IP, toque em **Transmitir esta tela** e aceite a captura.

Se o celular cria uma tela separada (DeX, Ready For), o vídeo vai para o monitor. Se não cria, o celular espelha em paisagem.
Ajustes ficam em `SendService.java`: `MAX_SIDE` (resolução) e `BITRATE`.

## Controle por toque
Toques no vídeo do receptor são enviados ao tablet, seja no monitor touch ou na tela do celular espelhado.
1. No tablet, toque em **Ativar controle por toque** e ligue "TelaPonte (controle por toque)" em Acessibilidade.
2. No Android 13 ou mais novo, com APK instalado fora da loja, a opção aparece bloqueada. Para liberar: Configurações > Apps > TelaPonte > ⋮ > **Permitir configurações restritas**.

Toque, toque longo, arrastar e gestos com vários dedos, como pinça e rotação, funcionam em tempo real (até 20 dedos).

## Monitor ou adaptador USB "MS Display" (MacroSilicon)
Alguns monitores portáteis e adaptadores USB→HDMI trazem um chip MacroSilicon MS91xx (IDs USB `534d:6021`, `534d:0821`, `345f:9132`, `345f:9133`, `345f:9135`). Esse chip recebe pixels pelo USB, sem saída de vídeo do celular. O TelaPonte conversa direto com ele, usando o protocolo do driver aberto [rhgndf/ms912x](https://github.com/rhgndf/ms912x):

- **Receptor:** um celular com o monitor/adaptador no USB, em **Receber tela**, manda o vídeo do tablet para o monitor.
- **Direto:** o próprio tablet ligado no monitor/adaptador, em **Mostrar no monitor USB (cabo)**, sem Wi-Fi.

Para ser mais rápido e mostrar a tela inteira:
- Lê a resolução nativa do monitor (EDID) e escolhe um modo do chip com a mesma proporção. O Android encaixa a tela com faixas pretas, sem cortar.
- Envia só o retângulo que mudou. Em USB 2.0 a tela inteira em 1080p dá cerca de 8 quadros/s; partes pequenas vão bem mais rápido.
- "Monitor USB nítido" usa a resolução nativa; desligado (padrão), usa no máximo 1280 de largura, mais fluido.

Feche o app MS Display antes, pois só um app pode usar o USB por vez.
Para conferir o chip, ligue o monitor/adaptador num PC Linux e rode `lsusb`.

Testes da lógica (modo, cores, retângulo): `./gradlew testDebugUnitTest`
