# ODE_MSGR

- Daniel Lidy (ic25b117@technikum-wien.at)
- Geldon Atashi (ic26b010@technikum-wien.at)
- Dio Dragaj (ic25b133@technikum-wien.at)

A lightweight desktop messenger application built in pure Java and JavaFX using TCP sockets, multithreading, and local File I/O — inspired by Signal.

- **Repository:** https://github.com/l1dy-fhtw/ODE_MSGR
- **Project Board:** https://github.com/users/l1dy-fhtw/projects/1

---

## Team (WS26 – Gruppe 3)

| Name | Personenkennzeichen | GitHub |
| :--- | :--- | :--- |
| Daniel Lidy | `ic25b117` | [@l1dy-fhtw](https://github.com/l1dy-fhtw) |
| Geldon Atashi | `ic26b010` | [@G3ldon](https://github.com/G3ldon) |
| Dio Dragaj | `ic25b133` | [@dio-proxy](https://github.com/dio-proxy) |

---

## Tech Stack & Constraints

- **Language:** Java (SE 21)
- **GUI Framework:** JavaFX
- **Build Tool:** Maven
- **Networking & Concurrency:** `java.net.ServerSocket` / `Socket`, `ObjectInputStream` / `ObjectOutputStream`, `Thread` / `Platform.runLater`
- **Security & Persistence:** Standard `javax.crypto` (RSA + AES) and `java.io` / `java.nio.file` (no external libraries)

---

## How to Run

### 1. Start the Server
Run `at.fhtw.odemsgr.server.ServerMain` in your IDE, or via Maven:

```bash
mvn compile exec:java -Dexec.mainClass="at.fhtw.odemsgr.server.ServerMain"
```

### 2. Start the JavaFX Client
Run `mvn javafx:run` (can be started multiple times to simulate multiple users):

```bash
mvn javafx:run
```

Log in with a username and password. Unknown usernames are registered automatically; accounts are stored on the server in `data/users.txt` (password hashed with SHA-256 and a per-user salt).

---

## Architecture Overview

```mermaid
flowchart LR
    subgraph Client["client (JavaFX)"]
        UI["ChatApp & Dialogs"]
        Net["ServerConnection (Socket + Thread)"]
        Store["FileStorage (Local File I/O)"]
        UI <--> Net
        UI <--> Store
    end

    subgraph Model["model (Shared)"]
        Msg["Message (abstract)\n├── SystemMessage\n└── TextMessage"]
    end

    subgraph Server["server (Java)"]
        Srv["ServerMain + ClientHandler"]
        Services["AuthService | ChatService\n(+ PP2–PP4 Plug-In Services)"]
        Srv --> Services
    end

    Net <== "TCP ObjectStreams" ==> Srv
```

---

## Project Roadmap & Feature Checklist

### PP1 – Must Haves *(Genügend)*
- [x] **Login & Active Contact List *(Networking)*:** UserInnen können sich mit Username/Credentials am Server anmelden und sehen eine Liste aktiver Kontakte.
- [x] **Real-Time 1:1 Chat *(Multithreading)*:** UserInnen können einen Kontakt auswählen und in Echtzeit Textnachrichten senden und empfangen, ohne dass das GUI blockiert.
- [x] **Local Persistence *(File I/O)*:** Die Chat-Verläufe sowie User-Daten werden lokal gespeichert und nach einem Neustart automatisch wieder geladen.

### PP2 – Should Haves *(Befriedigend)*
- [x] **Group Creation & Admin:** UserInnen können Gruppenchats erstellen (der Ersteller ist Admin) und andere Mitglieder zur Gruppe hinzufügen oder entfernen. Gruppen werden gespeichert und nach einem Neustart wieder geladen.
- [x] **Real-Time Group Messaging:** Nachrichten, die in einer Gruppe gesendet werden, werden allen Gruppenmitgliedern in Echtzeit zugestellt.
- [x] **Image Messaging & Download:** UserInnen können Bilddateien (`.png`/`.jpg`) in Einzel- und Gruppenchats versenden und empfangen/herunterladen.

### PP3 – Nice to Haves *(Gut)*
- [ ] **Persistent Chat Background:** UserInnen können einen persönlichen Chat-Hintergrund festlegen, der auch nach dem erneuten Einloggen erhalten bleibt.
- [ ] **Profile Picture & Bio:** UserInnen können ein persönliches Profilbild und eine kurze Bio hinterlegen, die für andere sichtbar sind.
- [ ] **Group Picture, Description & Co-Admins:** Gruppen-Admins können ein Gruppenbild und eine Gruppenbeschreibung festlegen sowie anderen Mitgliedern Admin-Rechte zuweisen.

### PP4 – Overkill *(Sehr gut)*
- [ ] **End-to-End Encryption:** Textnachrichten werden vor dem Senden über den Socket verschlüsselt (RSA für den Schlüsselaustausch, AES für die Nachrichten, `javax.crypto`).
- [ ] **Read Receipts & Typing Indicator:** UserInnen sehen pro Nachricht, ob sie zugestellt (`✓`) und gelesen (`✓✓`) wurde, sowie „tippt gerade…“ in Echtzeit.
- [ ] **Self-Destructing Messages:** UserInnen können pro Chat eine Lebensdauer festlegen (z. B. 30s, 1h, 1d), nach der Nachrichten automatisch überall gelöscht werden.