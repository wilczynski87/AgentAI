# Agent AI — etap 1

Jeden proces Ktor dla Karola Wilczyńskiego. Główny agent (Koog) bierze wiadomość użytkownika, woła Ollamę i oddaje odpowiedź. Open WebUI rozmawia z tym procesem jak z API OpenAI. Osobna strona w tym samym procesie zapisuje zgodę albo odmowę na jedną operację.

Etap 1 nie uruchamia narzędzi. Ekran zatwierdzeń działa na przykładowej operacji i na endpointcie, który dopisuje kolejne.

## Wersje

Zestaw jest złożony z aktualnych stabilnych wydań, które da się postawić razem. Kotlin 2.5.0 (2 grudnia 2026) jest nowszy, ale Ktor 3.6.2 i Koog 1.4.0 stoją na linii 2.3, więc zostajemy przy niej.

| Składnik | Wersja | Skąd |
| --- | --- | --- |
| Kotlin | 2.3.21 | Wersja, z którą zbudowano Ktor 3.6.2. Koog 1.4.0 wymaga 2.3.10 albo nowszego na JVM. |
| Ktor | 3.6.2 | BOM. Koog kompilowano z Ktor 3.3.3; w tym procesie wszystkie artefakty Ktor schodzą się na 3.6.2. |
| Koog | 1.4.0 | `ai.koog:koog-agents` |
| kotlinx-coroutines | 1.11.0 | Wersja z Ktor 3.6.2 (Koog deklaruje 1.10.2). |
| kotlinx-serialization | 1.11.0 | Wersja z Ktor 3.6.2. Samodzielnie jest już 1.13.0; zostajemy przy wersji Ktora. |
| Kotlin MCP SDK | 0.16.0 | Tylko numer. Nie ma go na classpath. Koog ciągnie własne 0.11.1, a klient MCP nie jest podłączony. |
| Ollama | 0.40.22 | Obraz `ollama/ollama:0.40.22`. Czat idzie na `POST /api/chat` (HTTP API Ollamy, bez osobnego numeru wersji ścieżki). |
| Open WebUI | 0.14.0 | Obraz `ghcr.io/open-webui/open-webui:0.14.0` |
| JDK | 21 | Koog wymaga 17 albo nowszego. |
| Gradle | 8.14.3 | Tą wersją budowano Koog 1.4.0. |
| JUnit | 5.14.5 | Testy HTTP z podmienionym agentem, bez Ollamy. |
| Logback / SLF4J | 1.6.8 / 2.0.20 | Log konsoli. |

### Koog, nie szkic

W dokumentacji pojawia się `simpleOllamaAIExecutor`. W stabilnym 1.4.0 tej funkcji nie ma: leży w artefakcie beta `prompt-executor-llms-all`. Ten projekt używa stabilnego API:

```kotlin
AIAgent(
    promptExecutor = MultiLLMPromptExecutor(OllamaClient(baseUrl)),
    llmModel = OllamaModels.Meta.LLAMA_3_2.copy(id = modelId),
    systemPrompt = "...",
)
```

Id modelu bierze się ze zmiennej `OLLAMA_MODEL`. Domyślnie `llama3.2`, czyli mały model instruct z biblioteki Ollama. Koog ma stałą `llama3.2:latest`; `ollama pull llama3.2` ściąga właśnie ten tag, a Ollama przyjmuje obie nazwy.

## Linux Mint

Potrzebny Docker i wtyczka Compose (`docker-compose-v2` w apt). Po dołożeniu użytkownika do grupy `docker` trzeba się przelogować.

```bash
sudo apt update
sudo apt install docker.io docker-compose-v2
sudo usermod -aG docker "$USER"
```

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

Otwórz [http://localhost:3000](http://localhost:3000). Logowania nie ma (`WEBUI_AUTH=False`). Wybierz model `agent.main`. To jedyny model z `GET /v1/models`.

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

Przy starcie leży jedna przykładowa operacja („Przykładowy odczyt notatek”). Przyciski **Zatwierdź** i **Odrzuć** dotyczą tylko tej operacji. Decyzja zostaje na stronie. Nic poza zapisem się nie wykonuje.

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

Ollama nasłuchuje na `http://localhost:11434` (to domyślna wartość `OLLAMA_BASE_URL`, gdy zmiennej nie ma).

```bash
ollama pull llama3.2
./gradlew :app:run
```

Port zmienia `PORT` (domyślnie 8080). Model zmienia `OLLAMA_MODEL`.

Testy kształtu API, z agentem-zaślepką:

```bash
./gradlew test
```

## Układ

Trzy moduły Gradle, jeden proces:

- `app` — Ktor: `/v1/chat/completions` (JSON i SSE), `/v1/models`, `/health`, strona `/approvals` i `/api/approvals`.
- `agent` — główny agent Kooga i jeden klient Ollama. Obok leżą puste szwy, żeby dało się je później wyjąć.
- `core` — typy zadania i poziomu uprawnienia oraz interfejs tablicy decyzji.

## Tylko szew, jeszcze nie zbudowane

- **Router modeli** (`ModelRouter`) — zawsze ten sam klient Ollama. Nie ma polityki wyboru.
- **Sub-agenty** (`SubAgentKind`: coding, research, system) — sam interfejs, zero implementacji.
- **MCP** (`McpServerEndpoint`) — miejsce na oficjalny serwer MCP. Klienta nie ma.
- **Pamięć** (`MemoryStore`) — miejsce na późniejszy magazyn.
- **Pliki** (`FilesystemGateway`) — miejsce na późniejszy dostęp do dysku.
- **Uprawnienia** — poziom jest typem przy zadaniu. Nie ma silnika, który by go egzekwował. Zgoda tylko zmienia stan rekordu.

Poza etapem 1: klient MCP, PostgreSQL, pgvector, polityka routingu, prawdziwe sub-agenty, Playwright, A2A, scheduler, OpenTelemetry, Kafka, Kubernetes.
