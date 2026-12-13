# BT Stress Tester

App Android (Kotlin + Jetpack Compose) para testes internos de QA: mede até que
ponto a placa Bluetooth do seu produto (caixa de som) aguenta tentativas
repetidas de conexão, tanto no perfil **Clássico (A2DP/áudio)** quanto em **BLE**.

## Uso pretendido

Ferramenta de uso interno, em ambiente controlado, contra hardware da própria
empresa. Use apenas com dispositivos de sua propriedade e autorização.

## Como rodar

1. Abra a pasta no Android Studio (Hedgehog ou mais recente) e deixe o Gradle
   sincronizar, ou suba para o GitHub e rode via Actions/CLI (`./gradlew assembleDebug`).
2. Antes de testar o módulo **Clássico**, pareie a placa manualmente uma vez
   nas Configurações do Android do celular de teste.
3. Abra o app, conceda as permissões de Bluetooth solicitadas.
4. Selecione o dispositivo pareado (para o módulo Clássico) e/ou digite o nome
   ou MAC da placa (para o módulo BLE, que faz o scan sozinho).
5. Escolha o modo (Clássico / BLE / Ambos), intervalo entre tentativas e número
   de ciclos (-1 = roda até a primeira falha).
6. "Iniciar teste" — acompanhe o log ao vivo. Ao final (ou ao parar manualmente),
   o resumo mostra taxa de sucesso, latência média, ciclo da primeira falha e
   máximo de conexões BLE simultâneas aceitas.
7. "Exportar CSV" salva o log completo em
   `Android/data/com.seuapp.btstress/files/Documents/` para anexar ao relatório de QA.

## Limitações técnicas importantes

- O perfil A2DP usa `connect()`/`disconnect()` via reflection (não são métodos
  públicos da API). É o caminho padrão usado em apps de diagnóstico de
  hardware, mas pode variar um pouco entre fabricantes de celular.
- O número de conexões BLE simultâneas também é limitado pelo chipset
  Bluetooth do **celular** usado no teste (tipicamente 4–7). Para isolar o
  limite real da placa, rode o mesmo teste em 2–3 celulares diferentes e
  compare os resultados.
- Para simular dezenas de conexões simultâneas de verdade (não limitadas pelo
  chipset de um único celular), considere complementar com múltiplos celulares
  em paralelo ou placas ESP32 dedicadas.

## Próximos passos sugeridos

- Gráfico de latência ao longo do tempo (para visualizar degradação).
- Modo "campanha": repetir o teste automaticamente em horários agendados.
- Alertas sonoros quando a taxa de falha ultrapassar um limiar.
