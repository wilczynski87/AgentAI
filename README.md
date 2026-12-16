# Agent AI — etap 1

Jeden proces Ktor dla Karola Wilczyńskiego. Główny agent (Koog) bierze wiadomość użytkownika, woła model i oddaje odpowiedź. Gdy `MODEL_PROVIDER` jest puste i jest `OPENROUTER_API_KEY`, jedno wywołanie darmowego modelu na OpenRouter ocenia zadanie, nazywa model odpowiedzi i oddaje poprawiony tekst po angielsku. Ollama dostaje zadanie tylko wtedy, gdy ten model uzna je za łatwe i szybkie. W pozostałych przypadkach odpowiada darmowy model z tej samej odpowiedzi. Płatne modele nie są domyślne. Reguły słów kluczowych nie wybierają modelu. Ustawione `MODEL_PROVIDER` wygrywa z tym wyborem. Odpowiedź czatu zostaje po polsku. Polecenia i adresy biorą się z oryginalnego polskiego tekstu. Open WebUI rozmawia z tym procesem jak z API OpenAI. Osobna strona w tym samym procesie zapisuje zgodę albo odmowę na jedną operację.

Jedno narzędzie Kooga, `request_approval`, dopisuje oczekujące zatwierdzenie. Nie wykonuje operacji i nie otwiera przeglądarki. Odpowiedź czatu podaje http://localhost:8080/approvals. `read_file` czyta od razu w katalogu projektu. `write_file` tylko prosi o zgodę i zmienia plik dopiero po zatwierdzeniu. Ścieżka poza tym katalogiem nie jest odmową: odczyt albo zapis dostaje jedno oczekujące zatwierdzenie i rusza dopiero po nim. `run_command` bez zapisu, usunięcia i instalacji rusza od razu w kontenerze, nie na hoście. Zapis, usunięcie i instalacja tworzą oczekujące zatwierdzenie i ruszają dopiero po zgodzie. `fetch_url` pobiera stronę od razu, bez zatwierdzenia, przez gotowy serwer MCP. Wypowiedzi czatu zostają w PostgreSQL. Do modelu idzie krótkie podsumowanie starszych wypowiedzi i dwie ostatnie, nie cała historia. Krótki fakt zapisany w jednej rozmowie jest szukany w pgvector i może wrócić w innej. Ekran działa też na przykładowej operacji i na endpoincie, który dopisuje kolejne.

## Wersje

Zestaw jest złożony z aktualnych stabilnych wydań, które da się postawić razem. Kotlin 2.5.0 (2 grudnia 2026) jest nowszy, ale Ktor 3.6.2 i Koog 1.4.0 stoją na linii 2.3, więc zostajemy przy niej.

| Składnik | Wersja | Skąd |
| --- | --- | --- |
| Kotlin | 2.3.21 | Wersja, z którą zbudowano Ktor 3.6.2. Koog 1.4.0 wymaga 2.3.10 albo nowszego na JVM. |
| Ktor | 3.6.2 | BOM. Koog kompilowano z Ktor 3.3.3; w tym procesie wszystkie artefakty Ktor schodzą się na 3.6.2. |
| Koog | 1.4.0 | `ai.koog:koog-agents` |
| kotlinx-coroutines | 1.11.0 | Wersja z Ktor 3.6.2 (Koog deklaruje 1.10.2). |
| kotlinx-serialization | 1.11.0 | Wersja z Ktor 3.6.2. Samodzielnie jest już 1.13.0; zostajemy przy wersji Ktora. |
| Kotlin MCP SDK | 0.16.0 | Klient `io.modelcontextprotocol:kotlin-sdk`. Polecenia: gotowy `mcp-server-commands` za `supergateway`. Strony: oficjalny `mcp-server-fetch` 2026.12.11. Oba w osobnych kontenerach. |
| Ollama | 0.40.22 | Obraz `ollama/ollama:0.40.22`. Czat idzie na `POST /api/chat` (HTTP API Ollamy, bez osobnego numeru wersji ścieżki). |
| Open WebUI | 0.14.0 | Obraz `ghcr.io/open-webui/open-webui:0.14.0` |
| JDK | 21 | Koog wymaga 17 albo nowszego. |
| Gradle | 8.14.3 | Tą wersją budowano Koog 1.4.0. |
| JUnit | 5.14.5 | Testy HTTP z podmienionym agentem, bez Ollamy. |
| Logback / SLF4J | 1.6.8 / 2.0.20 | Log konsoli. |

### Koog, nie szkic

W dokumentacji pojawiają się `simpleOllamaAIExecutor`, `simpleOpenAIExecutor` i `simpleAnthropicExecutor`. W stabilnym 1.4.0 tych funkcji nie ma: leżą w artefakcie beta `prompt-executor-llms-all`. Ten projekt używa stabilnego API: `MultiLLMPromptExecutor` oraz `OllamaClient`, `OpenAILLMClient(apiKey)` albo `AnthropicLLMClient(apiKey)`. OpenRouter to ten sam klient OpenAI z adresem `https://openrouter.ai/api/v1`. Id modelu jest kopią stałej z katalogu Kooga (`llama3.2`, `gpt-4o-mini`, `claude-haiku-4-5`), z podmienionym `id`, gdy zmienna modelu jest ustawiona.

`ollama pull llama3.2` ściąga tag, który Ollama przyjmuje też jako `llama3.2:latest`.

## Linux Mint

Potrzebny Docker i wtyczka Compose (`docker-compose-v2` w apt). Po dołożeniu użytkownika do grupy `docker` trzeba się przelogować.

```bash
sudo apt update
sudo apt install docker.io docker-compose-v2
sudo usermod -aG docker "$USER"
```

## Klucze

Skopiuj przykład i uzupełnij go na dysku. Plik `.env` jest w `.gitignore` i nie wchodzi do repozytorium. Nie wklejaj kluczy do czatu.

```bash
cp .env.example .env
```

Potem w edytorze, lokalnie, wpisz klucz w linii `OPENROUTER_API_KEY`, `OPENAI_API_KEY` albo `ANTHROPIC_API_KEY`. W tym README wartość zostaje pusta:

```
MODEL_PROVIDER=openai
OPENAI_API_KEY=
OPENAI_MODEL=gpt-4o-mini
```

albo

```
MODEL_PROVIDER=anthropic
ANTHROPIC_API_KEY=
ANTHROPIC_MODEL=claude-haiku-4-5
```

`MODEL_PROVIDER` przyjmuje `ollama`, `openrouter`, `openai` albo `anthropic`. Ustawiona wartość obowiązuje każde wywołanie. Pusta, przy obecnym `OPENROUTER_API_KEY`, oddaje wybór jednemu darmowemu wywołaniu na `https://openrouter.ai/api/v1`: model `nvidia/nemotron-3.5-lightning:free` klasyfikuje zadanie, nazywa darmowy model odpowiedzi i tłumaczy tekst na angielski. Ollama dostaje tylko zadanie uznane za łatwe i szybkie. Inaczej odpowiada nazwany szybki model z przyrostkiem `:free`. Nieznane, płatne albo wielkie id (`nvidia/nemotron-3-ultra-550b-a55b:free`) spada do `nvidia/nemotron-3.5-lightning:free`. Model, który zwraca 429 albo milczy, jest pomijany. Klucze OpenAI i Anthropic nie wchodzą do tego wyboru. Bez `OPENROUTER_API_KEY` zostaje Ollama, także dla trudnego zadania. Nierozpoznana wartość `MODEL_PROVIDER` zostawia Ollamę. Gdy wybierzesz dostawcę chmurowego, a odpowiadający klucz jest pusty, proces też zostaje przy Ollamie i pisze o tym jedną linię w logu (bez wartości klucza). Pusty `OPENROUTER_MODEL` przy jawnym `MODEL_PROVIDER=openrouter` oznacza `nvidia/nemotron-3.5-lightning:free`. Pusty `OPENAI_MODEL` oznacza `gpt-4o-mini`, pusty `ANTHROPIC_MODEL` oznacza `claude-haiku-4-5`. Te dwa płatne modele działają tylko przy jawnym dostawcy.

`OPENAI_API_KEY` w `.env` jest kluczem do API OpenAI, którego używa Koog. W Compose Open WebUI ma osobną wartość `local-dev`: to tylko hasło, którym panel woła nasz proces. Nie wstawiaj tam klucza OpenAI ani Anthropic.

Compose czyta `.env`, gdy plik istnieje. Adres Ollamy z pliku nie wygrywa w kontenerze: `OLLAMA_BASE_URL` zostaje `http://ollama:11434`.

W katalogu repozytorium:

```bash
docker compose up --build
```

W drugim terminalu, gdy kontener Ollamy już stoi:

```bash
docker compose exec ollama ollama pull llama3.2
```

Pierwsze pobranie modelu trwa. Bez tego czat zwróci błąd bramy (502), a ekran zatwierdzeń i tak działa.

### Czat

Otwórz [http://localhost:3001](http://localhost:3001). Logowania nie ma (`WEBUI_AUTH=False`). Wybierz model `agent.main`. To jedyny model z `GET /v1/models`.

Open WebUI woła nasz proces zmiennymi (ustawione w `compose.yaml`):

| Zmienna | Wartość | Po co |
| --- | --- | --- |
| `ENABLE_OPENAI_API` | `True` | Włącza połączenie zgodne z OpenAI. |
| `OPENAI_API_BASE_URL` | `http://ai-agent:8080/v1` | Baza, do której Open WebUI dokleja `/models` i `/chat/completions`. Kończy się na `/v1`, bez dodatkowego ukośnika. |
| `OPENAI_API_KEY` | `local-dev` | Nagłówek `Authorization: Bearer`. Etap 1 klucza nie sprawdza. |
| `ENABLE_OLLAMA_API` | `False` | Lista modeli ma przyjść z Ktora, nie z Ollamy obok. |
| `ENABLE_PERSISTENT_CONFIG` | `False` | `OPENAI_API_BASE_URL` jest ConfigVar. Bez tego pierwsze uruchomienie zapisuje adres w bazie Open WebUI i późniejsza zmiana zmiennej nic nie zmienia. |
| `WEBUI_AUTH` | `False` | Lokalny czat bez konta. |

Kontenery widzą się po nazwie usługi. Z hosta Ollama jest pod `http://localhost:11434`, a proces Ktor pod `http://localhost:8080`. W Compose adres Ollamy to `http://ollama:11434` (zmienna `OLLAMA_BASE_URL`).

### Zatwierdzenia

[http://localhost:8080/approvals](http://localhost:8080/approvals)

Przy starcie leży jedna przykładowa operacja („Przykładowy odczyt notatek”). Przyciski **Zatwierdź** i **Odrzuć** dotyczą jednej operacji. Sama decyzja zostaje na stronie. Zapis pliku wykonuje się dopiero tutaj, po zatwierdzeniu. Polecenie (`run_command`) bez zapisu, usunięcia i instalacji rusza od razu w kontenerze `mcp-shell`. Zapis, usunięcie i instalacja czekają tutaj i ruszają dopiero po zatwierdzeniu. Pobranie strony (`fetch_url`) rusza od razu w kontenerze `mcp-fetch`, bez zatwierdzenia. Zanim prompt trafi do modelu, pisownia użytkownika jest poprawiana, a treść idzie po angielsku. Odpowiedź czatu zostaje po polsku. Strona i komenda bez zmiany komputera nie pytają o zgodę. Zapis, usunięcie i instalacja mają własną zgodę. Ten sam krok albo to samo zatwierdzenie drugi raz zatrzymuje agenta. Wynik zmiany komputera trafia do tej samej rozmowy, bez kolejnej wiadomości. Jeśli zadanie było czymś więcej niż samym pobraniem, na przykład szkicem ogłoszenia, agent dokańcza je na pobranej treści. Ogłoszenie nie jest nigdzie publikowane.

Gdy użytkownik prosi w czacie o zatwierdzenie, agent woła `request_approval`. Tytuł bierze z prośby. W odpowiedzi jest dokładnie `http://localhost:8080/approvals`. Agent nie otwiera okna przeglądarki.

Odczyt (`read_file`) w katalogu `ALLOWED_FILES_DIR` nie wymaga zgody. Pusta zmienna oznacza katalog procesu. W Compose jest to `/workspace`, czyli zamontowany katalog projektu. Zapis (`write_file`) w tym katalogu tworzy jedno oczekujące zatwierdzenie i nie zmienia pliku, dopóki nie zostanie zatwierdzone. Ścieżka poza katalogiem, także przez `..` albo dowiązanie, nie jest odmową: odczyt i zapis dostają po jednym oczekującym zatwierdzeniu i wykonują się dopiero po zgodzie. Wynik odczytu poza katalogiem trafia od razu do tej samej rozmowy.

`run_command` woła gotowy serwer `mcp-server-commands` przez klienta Kotlin MCP SDK. Puste `MCP_SHELL_URL` oznacza brak poleceń. W Compose adres to `http://mcp-shell:3001/mcp`. Kontener poleceń nie montuje projektu i nie dostaje gniazda Dockera.

`fetch_url` woła oficjalny serwer `mcp-server-fetch` (narzędzie `fetch`). Puste `MCP_FETCH_URL` oznacza brak pobierania. W Compose adres to `http://mcp-fetch:3001/mcp`. Adres jest pobierany od razu, bez zatwierdzenia.

Nowe oczekujące dopisuje endpoint:

```bash
curl -s -X POST http://localhost:8080/api/approvals \
  -H 'Content-Type: application/json' \
  -d '{"operation":"Zapis pliku raport.txt","requiredPermission":"WRITE","requestedBy":"agent.main"}'
```

`requiredPermission` to `READ`, `WRITE` albo `EXECUTE`.

### Czat z linii poleceń

Ollama musi działać i mieć model. Testy w Gradle Ollamy nie wołają.

```bash
curl -s http://localhost:8080/health

curl -s http://localhost:8080/v1/models

curl -s http://localhost:8080/v1/chat/completions \
  -H 'Content-Type: application/json' \
  -d '{"model":"agent.main","messages":[{"role":"user","content":"Powiedz cześć jednym zdaniem."}]}'
```

Strumień (`stream: true`) to zdarzenia SSE: linie `data: {...}`, na końcu `data: [DONE]`.

```bash
curl -N http://localhost:8080/v1/chat/completions \
  -H 'Content-Type: application/json' \
  -d '{"model":"agent.main","stream":true,"messages":[{"role":"user","content":"Powiedz cześć jednym zdaniem."}]}'
```

Odpowiedź bez strumienia ma `object: chat.completion`, model `agent.main` i `choices[0].message` z rolą `assistant`. Inny model dostaje 404.

## Bez Dockera, na hoście

Ollama nasłuchuje na `http://localhost:11434` (to domyślna wartość `OLLAMA_BASE_URL`, gdy zmiennej nie ma). `./gradlew :app:run` czyta `.env` z katalogu repozytorium. Zmienna już ustawiona w powłoce wygrywa z plikiem.

```bash
ollama pull llama3.2
./gradlew :app:run
```

Port zmienia `PORT` (domyślnie 8080). Model lokalny zmienia `OLLAMA_MODEL`. Dostawcę zmienia `MODEL_PROVIDER` w `.env`, jak w sekcji „Klucze”.

Testy kształtu API, z agentem-zaślepką:

```bash
./gradlew test
```

## Układ

Trzy moduły Gradle, jeden proces:

- `app` — Ktor: `/v1/chat/completions` (JSON i SSE), `/v1/models`, `/health`, strona `/approvals` i `/api/approvals`, panel `/panel`. Czat zostaje w Open WebUI.
- `agent` — główny agent Kooga oraz agenci kodu, research i system w tym samym procesie, `request_approval`, pliki `read_file` i `write_file`, `run_command`, `fetch_url` oraz przeglądarka Playwright. Przy pustym `MODEL_PROVIDER` darmowy model online wybiera Ollamę albo inny darmowy model. Jawne `MODEL_PROVIDER` wygrywa.
- `core` — typy zadania i poziomu uprawnienia oraz interfejs tablicy decyzji.

## Tylko szew, jeszcze nie zbudowane

- **Router modeli** (`ModelRouter`) — `MODEL_PROVIDER` jest nadpisaniem. Puste: jedno wywołanie darmowego modelu online klasyfikuje zadanie i nazywa model. Ollama tylko dla zadania łatwego i szybkiego. Domyślna odpowiedź idzie do darmowego modelu. Płatne modele nie są domyślne.
- **Sub-agenty** — agenci kodu, research i system są w tym procesie. Jedna decyzja wybiera jedną rolę, oddaje jej to jedno zadanie i zwraca jej wynik. Odczyt w katalogu projektu jest od razu. Zapis w nim oraz odczyt i zapis poza nim czekają na jedno zatwierdzenie. Komenda bez zmiany komputera rusza od razu w kontenerze, nie na hoście. Zapis, usunięcie i instalacja czekają na zgodę.
- **MCP** (`McpServerEndpoint`) — `run_command` woła gotowy serwer `mcp-server-commands`, a `fetch_url` oficjalny `mcp-server-fetch`. Otwarcie strony i kliknięcie wołają oficjalny `@playwright/mcp` (`browser_navigate`, `browser_click`). Otwarcie i kliknięcie czekają na zatwierdzenie. Polecenie bez zmiany komputera i pobranie strony ruszają od razu. Każde działa w osobnym kontenerze. Zwykły odczyt tekstu, na przykład `https://example.com`, zostaje przy `fetch_url`. Zwrot „Otwórz w przeglądarce: https://…” albo „Kliknij w przeglądarce: …” idzie do Playwright.
- **Pamięć** (`ConversationMemory`) — wypowiedzi czatu w PostgreSQL. Do modelu idzie krótkie podsumowanie i dwie ostatnie wypowiedzi, nie cała historia. Restart procesu agenta tego nie kasuje. Krótkie fakty użytkownika idą osobno do pgvector i wracają w nowej rozmowie, gdy pasują do pytania. Fakty nazwanego projektu są trzecią tabelą: pytanie o projekt widzi tylko jego fakty.
- **Przypomnienia** — jedno na raz, w tym samym procesie, bez osobnej kolejki. „Przypomnij za 1 minutę: …” czeka. Gdy czas minie, wynik zostaje przy tej rozmowie i następna jej wiadomość go dostaje. Inna rozmowa go nie widzi.
- **Uprawnienia** — poziom jest typem przy zadaniu. Zgoda na zapis pliku wykonuje ten zapis, także poza katalogiem projektu. Zgoda na odczyt poza katalogiem wykonuje ten odczyt. Zgoda na zapis, usunięcie albo instalację uruchamia tę komendę w kontenerze. Strona jest pobierana bez zgody. Zgoda na otwarcie albo kliknięcie wykonuje tę jedną akcję w kontenerze Playwright. Inna zgoda tylko zmienia stan rekordu.
- **Ślady** — wywołanie modelu, narzędzia i decyzja zatwierdzenia. Domyślnie konsola. `OTEL_TRACES_EXPORTER=otlp` i `OTEL_EXPORTER_OTLP_ENDPOINT` wysyłają je dalej. Compose nie stawia kolektora.
- **A2A** — „Wyślij do peera: …” to jedna wiadomość zadania (`PeerTask`) od głównego agenta do peera `loopback` w tym samym procesie. Agent dostaje odpowiedź peera. Przeniesienie agenta na inną maszynę nie jest zrobione.

Poza etapem 1: limity wydatków, Kafka, Kubernetes.
