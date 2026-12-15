# 📖 ReadFlow AI (Humanize)

> **An AI-powered reading companion** — upload your books, track your progress, get smart AI-generated spoiler nudges when you go inactive, and discover what to read next from your personal library.

[![Status](https://img.shields.io/badge/status-in%20development-yellow)]()
[![Java](https://img.shields.io/badge/java-21-blue)]()
[![Spring Boot](https://img.shields.io/badge/spring--boot-3.3.2-green)]()
[![License](https://img.shields.io/badge/license-MIT-lightgrey)]()

---

## 📌 Table of Contents

- [What is ReadFlow AI?](#what-is-readflow-ai)
- [Feature Roadmap](#feature-roadmap)
  - [V1 — Original MVP](#v1--original-mvp-locked)
  - [V2 — Enhanced Features](#v2--enhanced-features-new-ideas)
- [Architecture](#architecture)
- [Tech Stack](#tech-stack)
- [Database Schema](#database-schema)
- [Kafka Event Bus](#kafka-event-bus)
- [Step-by-Step Implementation Plan](#step-by-step-implementation-plan)
- [Running Locally](#running-locally)
- [Environment Variables](#environment-variables)
- [API Reference](#api-reference)
- [Deployment](#deployment)

---

## What is ReadFlow AI?

Most people have a graveyard of half-read books. ReadFlow AI fixes that.

You upload your PDFs (or browse a free public catalog). The app tracks where you stopped. When you go quiet for too long, it sends you an email with an **AI-crafted spoiler teaser** — a short, high-curiosity hook pulled from the exact pages you haven't read yet — to pull you back in.

Behind the scenes:
- PDFs are extracted and indexed into a vector database for semantic search
- A rolling AI summary tracks "what happened so far" without re-reading the whole book every time
- Recommendations come from your own library based on your reading patterns

**No generic summaries. No borrowed books. Your library. Your pace. Smart reminders.**

---

## Feature Roadmap

### V1 — Original MVP (Locked)

These are the features from the initial architecture discussion (March 2026).

| Feature | Status | Notes |
|---|---|---|
| Google login (OAuth/OIDC) | 🔲 Planned | Backend token verification, no client-side trust |
| Upload private PDFs to Cloudflare R2 | 🔲 Planned | Pre-signed URL flow, no public raw URLs |
| Text extraction from PDFs | 🔲 Planned | Fast path for text-based PDFs |
| OCR fallback for scanned PDFs | 🔲 Planned | Tesseract when text density is low |
| AI metadata cleanup (title, author, genre) | 🔲 Planned | Gemini API call post-extraction |
| Read book in-app (distraction-free view) | 🔲 Planned | Center column, paper texture, progress rail |
| Track reading progress & bookmarks | 🔲 Planned | Per user/book checkpoint |
| Activity tracking (open, page-turn, session-end) | 🔲 Planned | Feeds recommendation engine |
| AI spoiler notification emails | 🔲 Planned | Unread segments → Gemini → Brevo email |
| User notification preferences | 🔲 Planned | Quiet hours, cooldown, spoiler intensity |
| Book recommendations from private library | 🔲 Planned | Based on progress + activity signals |
| React web frontend | 🔲 Planned | Tailwind + Framer Motion |

---

### V2 — Enhanced Features (New Ideas)

These are the upgraded ideas added after the initial architecture review.

#### 💡 Feature: Rolling AI Summary (Token-Minimized)

**Problem:** Re-summarizing the entire book read so far on every LLM call is expensive. A 300-page book costs ~50,000 tokens per summary call.

**Solution: Hierarchical Rolling Summarization**

```
Instead of:
  LLM(entire_book_read_so_far) → summary     ← expensive, grows linearly

Do this:
  LLM(previous_rolling_summary + only_new_chunk) → updated_summary  ← stays flat
```

- Each time the user finishes a session, only the **new segments** + the **previous compressed summary** are sent to the LLM
- The LLM produces an updated rolling summary stored in the DB
- If the rolling summary itself grows too large, a compression step halves it
- When user asks "what happened so far?" → **just return the stored summary, no LLM call at all**

**Token cost comparison:**

| Approach | Tokens/call | Cost at scale |
|---|---|---|
| Naive full-book | ~30,000–50,000 | 💸 Unsustainable |
| Rolling summary only | ~500–1,000 | ✅ Good |
| Rolling summary + RAG | ~300–800 | ✅✅ Best |

---

#### 💡 Feature: Public Book Catalog (Project Gutenberg)

**Problem:** An empty library on signup kills user retention.

**Solution:** Pre-index **Project Gutenberg's 70,000+ public domain books** as a free shared catalog.

- Books are public domain — 100% legal to distribute and use commercially
- Embeddings stored **once**, shared across all users (major cost saving)
- User can browse, search semantically, and start reading immediately without uploading
- Sources: Project Gutenberg, Standard Ebooks (cleaner reformatted versions)

---

#### 💡 Feature: Public / Private Book Visibility

Every book in the system has a visibility flag:

| Visibility | Source | Storage | Embeddings |
|---|---|---|---|
| `PUBLIC` | Project Gutenberg / pre-indexed catalog | Shared | Stored once for all users |
| `PRIVATE` | User-uploaded PDF | Per-user R2 bucket path | Stored per user |

Users can also toggle their uploaded books:
- **Private (default):** Only they can see and read it
- **Public:** Share with the community (opt-in, good for DRM-free personal works)

---

#### 💡 Feature: Vector Search + RAG (Semantic Book Search & Token Optimization)

**Problem:** Sending entire book chapters to the LLM for spoilers/summaries is expensive and slow.

**Solution: Retrieval-Augmented Generation (RAG)**

```
Traditional flow (expensive):
  LLM("Summarize chapters 1–14: {14,000 words of text}")
  → ~8,000 tokens

RAG flow (cheap):
  1. User reads chapter 5
  2. Embed the context: "motivation, chapter 5 events"
  3. pgvector search → top 5 most relevant passages (from any chapter)
  4. LLM("Using these passages: {5 paragraphs}, update the summary")
  → ~600 tokens ✅
```

**Vector DB choice:** `pgvector` extension on existing PostgreSQL.
No new database service — just an extension on the Postgres instance already in the stack.

For spoiler generation:
```
1. Fetch rolling_summary (stored, cheap)
2. Vector search unread segments → top 3 "most intriguing" passages
3. LLM(rolling_summary + 3 unread chunks) → spoiler teaser
→ ~800 tokens total regardless of book length
```

---

## Architecture

### System Diagram

```
┌─────────────────────────────────────────────────────────┐
│                    React Web Client                      │
│         (Tailwind CSS + Framer Motion + Sora font)       │
└────────────────────────┬────────────────────────────────┘
                         │ HTTPS
                         ▼
┌─────────────────────────────────────────────────────────┐
│                    API Gateway :8080                     │
│              (single public entrypoint)                  │
└──┬──────┬──────┬──────┬──────┬──────┬──────┬───────────┘
   │      │      │      │      │      │      │
   ▼      ▼      ▼      ▼      ▼      ▼      ▼
 auth   library  ingest  reader  activ  reco  notif   ai
 :8081  :8082   :8083   :8084   :8085  :8086  :8087  :8088

All services publish/consume events via:
┌──────────────────────────────────────────────┐
│         Apache Kafka / Redpanda              │
│  Topics: user.lifecycle, book.uploaded,      │
│  book.processing, reader.progress,           │
│  reader.activity, notification.lifecycle     │
└──────────────────────────────────────────────┘

Shared data stores:
┌───────────────────┐  ┌────────────────────┐  ┌──────────────┐
│  PostgreSQL 16    │  │  Cloudflare R2     │  │    Redis     │
│  + pgvector ext   │  │  (S3-compatible)   │  │  cache/rate  │
│  schema-per-svc   │  │  PDFs + artifacts  │  │  limit/dedup │
└───────────────────┘  └────────────────────┘  └──────────────┘

External services:
┌─────────────────┐  ┌─────────────────┐  ┌──────────────┐
│  Gemini API     │  │   Brevo Free    │  │  Google OIDC │
│  (LLM + embed)  │  │  (email sender) │  │  (auth)      │
└─────────────────┘  └─────────────────┘  └──────────────┘
```

### Book Processing Pipeline

```
1. Client → GET /api/library/books/upload-intent
                ↓
2. library-service → pre-signed R2 URL returned
                ↓
3. Client uploads PDF directly to R2 (no server proxy)
                ↓
4. Client → POST /api/library/books/uploaded
                ↓
5. library-service → emits [book.uploaded] to Kafka
                ↓
6. ingestion-service consumes [book.uploaded]
   ├── Download PDF from R2
   ├── Check text density
   ├── If low → Tesseract OCR fallback
   ├── Chunk into segments (~500 tokens each)
   ├── Generate embeddings via Gemini embedding API
   ├── Store segments + vectors in pgvector (ingestion schema)
   └── Emit [BOOK_PROCESSING_COMPLETED]
                ↓
7. ai-service consumes [BOOK_METADATA_EXTRACTED]
   └── Normalize title/author/genre, write back to library
```

### Rolling Summary Flow

```
User finishes reading session
        ↓
reader-service → emits [READER_PROGRESS_UPDATED]
        ↓
ai-service consumes [READER_PROGRESS_UPDATED]
        ↓
  1. Fetch ai.rolling_summaries WHERE user_id + book_id
  2. Fetch new book_segments since last_summarized_segment_id
  3. If no new segments → skip (no LLM call)
  4. LLM call:
       system: "You are a book tracker. Be concise."
       user:   "Previous summary: {rolling_summary}
                New sections: {new_chunks}
                Update summary in ≤400 words."
  5. Store updated summary + update pointer
  6. If summary_token_count > 600 → compress step
```

### Spoiler Notification Flow

```
activity-service → emits [READER_ACTIVITY_RECORDED]
        ↓
notification-service checks:
  - user inactive > threshold?
  - reminders enabled?
  - cooldown expired?
        ↓ YES
notification-service → emits [NOTIFICATION_SPOILER_REQUESTED]
        ↓
ai-service:
  1. Load rolling_summary (DB, no LLM needed)
  2. pgvector search: top 3 unread segments ranked by "curiosity potential"
  3. LLM("Write a 3-sentence spoiler teaser using:
          summary={rolling_summary}
          unread_hooks={top_3_segments}")
  4. Emit [NOTIFICATION_SPOILER_GENERATED]
        ↓
notification-service:
  - Check user quiet hours window
  - Send email via Brevo API
  - Emit [NOTIFICATION_EMAIL_SENT]
```

---

## Tech Stack

### Backend

| Layer | Technology | Notes |
|---|---|---|
| Language | Java 21 | Required, not JRE-only |
| Framework | Spring Boot 3.3.2 | Multi-module Maven |
| API | Spring Web (REST) | Per-service controllers |
| Database | PostgreSQL 16 | Single instance, schema-per-service |
| Vector Search | pgvector | Extension on existing Postgres |
| ORM | Spring Data JPA | Hibernate dialect |
| Migrations | Flyway | Per-service migration scripts |
| Messaging | Apache Kafka / Redpanda (local) | Aiven Free in production |
| Object Storage | Cloudflare R2 | S3-compatible, free egress |
| Cache | Redis | Rate limits, job dedup, session cache |
| Auth | Google OIDC + Auth0 java-jwt 4.4.0 | Backend token verification |
| Email | Brevo Free API | Transactional + reminder emails |
| LLM | Gemini Developer API | Free tier, text generation |
| Embeddings | Gemini `text-embedding-004` | 1500 RPM free tier |
| OCR | Tesseract | Fallback for scanned PDFs |
| Monitoring | Spring Boot Actuator | Health + metrics endpoints |

### Frontend (Planned)

| Layer | Technology |
|---|---|
| Framework | React |
| Styling | Tailwind CSS |
| Animation | Framer Motion |
| Fonts | Sora (headings) + Manrope (body) |
| Icons | Lucide React |
| HTTP Client | Axios or React Query |

### Shared Platform Modules

- `platform/shared-contracts` — Domain event envelope, type enums, payload records (shared across all services)
- `platform/shared-kafka` — Topic name constants + `DomainEventPublisher` utility

---

## Database Schema

### Core Tables (schema-per-service)

```sql
-- AUTH
auth.users          (id, google_sub, email, name, avatar_url, created_at)
auth.sessions       (id, user_id, refresh_token_hash, expires_at)

-- LIBRARY
library.books       (id, title, author, genre, cover_url, visibility[PUBLIC/PRIVATE],
                     processing_status[PENDING/PROCESSING/READY/FAILED], source[UPLOAD/GUTENBERG])
library.user_books  (id, user_id, book_id, owned_at)

-- INGESTION
ingestion.book_artifacts  (id, book_id, artifact_type, r2_key, created_at)
ingestion.book_segments   (id, book_id, segment_index, content TEXT,
                           embedding VECTOR(768),   -- pgvector column
                           token_count INT)

-- READER
reader.progress     (id, user_id, book_id, last_segment_id, percent_complete, updated_at)
reader.bookmarks    (id, user_id, book_id, segment_id, note, created_at)

-- ACTIVITY
activity.events_daily (id, user_id, book_id, date, pages_read, session_count,
                        total_minutes, last_active_at)

-- AI (new in V2)
ai.rolling_summaries (id, user_id, book_id, summary TEXT,
                       last_summarized_segment_id,
                       summary_token_count INT, updated_at)
ai.prompt_log        (id, user_id, book_id, prompt_type, token_count,
                       created_at)  -- masked, minimal logging

-- RECOMMENDATION
recommendation.scores (id, user_id, book_id, score FLOAT, signals JSONB, updated_at)

-- NOTIFICATION
notification.preferences  (id, user_id, reminders_enabled, quiet_hours_start,
                            quiet_hours_end, spoiler_intensity[LOW/MEDIUM/HIGH],
                            inactivity_threshold_days, cooldown_minutes)
notification.delivery_log (id, user_id, book_id, type, status, sent_at)
```

---

## Kafka Event Bus

6 compact topics (Aiven Free tier compatible — keep count small):

| Topic | Events Carried |
|---|---|
| `user.lifecycle` | `USER_AUTHENTICATED` |
| `book.uploaded` | `BOOK_UPLOADED` |
| `book.processing` | `BOOK_PROCESSING_STARTED`, `BOOK_METADATA_EXTRACTED`, `BOOK_PROCESSING_COMPLETED`, `BOOK_PROCESSING_FAILED` |
| `reader.progress` | `READER_PROGRESS_UPDATED` |
| `reader.activity` | `READER_ACTIVITY_RECORDED` |
| `notification.lifecycle` | `NOTIFICATION_SPOILER_REQUESTED`, `NOTIFICATION_SPOILER_GENERATED`, `NOTIFICATION_EMAIL_SENT`, `NOTIFICATION_EMAIL_FAILED` |

---

## Step-by-Step Implementation Plan

### Phase 0 — Foundation (Do this first)

- [ ] Install JDK 21 and verify `javac` is available
- [ ] Start local infra (Postgres + Redpanda + Kafka UI):
  ```bash
  cd backend
  docker compose -f infra/docker-compose.local.yml up -d
  ```
- [ ] Copy env template:
  ```bash
  cp infra/local-dev.env.example infra/local-dev.env
  ```
- [ ] Enable `pgvector` extension on Postgres:
  ```sql
  CREATE EXTENSION IF NOT EXISTS vector;
  ```
- [ ] Verify all services compile:
  ```bash
  ./mvnw clean compile -DskipTests
  ```

---

### Phase 1 — Auth + API Gateway

**Goal:** Users can log in with Google and receive a JWT.

- [ ] `auth-service`:
  - [ ] `POST /api/auth/google/id-token` — verify Google ID token via `google-api-client`, issue app JWT
  - [ ] `POST /api/auth/refresh` — rotate access/refresh token pair
  - [ ] Flyway migration: `auth.users`, `auth.sessions`
  - [ ] Publish `USER_AUTHENTICATED` to `user.lifecycle`

- [x] `api-gateway`:
  - [x] Route all `/api/**` traffic to downstream services
  - [x] JWT validation middleware (validate against `AUTH_JWT_SECRET`)
  - [x] Pass `X-User-Id` header to downstream services after validation

**Verify:** `POST /api/auth/google/id-token` returns `{accessToken, refreshToken}`

---

### Phase 2 — Library + Upload

**Goal:** Users can upload a private PDF to Cloudflare R2.

- [ ] `library-service`:
  - [ ] Flyway migration: `library.books`, `library.user_books`
  - [ ] `POST /api/library/books/upload-intent` — generate pre-signed R2 PUT URL
  - [ ] `POST /api/library/books/uploaded` — record book metadata, emit `BOOK_UPLOADED`
  - [ ] `GET /api/library/books/user/{userId}` — list user's books with processing status
  - [ ] Add `visibility` field (`PUBLIC`/`PRIVATE`) to `library.books`

- [ ] Cloudflare R2 setup:
  - [ ] Create R2 bucket `humanize-books`
  - [ ] Set `R2_ENDPOINT`, `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY` in env

**Verify:** Upload intent returns a pre-signed URL; book appears in user's library as `PENDING`

---

### Phase 3 — Ingestion + Vector Indexing

**Goal:** Uploaded PDFs are extracted, chunked, and embedded into pgvector.

- [ ] `ingestion-service`:
  - [ ] Flyway migration: `ingestion.book_artifacts`, `ingestion.book_segments` (with `embedding VECTOR(768)` column)
  - [ ] Consume `BOOK_UPLOADED`
  - [ ] Download PDF from R2
  - [ ] Extract text (Apache PDFBox or iText)
  - [ ] If text density < threshold → Tesseract OCR fallback
  - [ ] Chunk into ~500-token segments
  - [ ] Call Gemini `text-embedding-004` API for each chunk
  - [ ] Store segments + vector in `ingestion.book_segments`
  - [ ] Emit `BOOK_PROCESSING_COMPLETED` or `BOOK_PROCESSING_FAILED`
  - [ ] `GET /api/ingestion/books/{bookId}/status`

- [ ] `ai-service` (metadata):
  - [ ] Consume `BOOK_METADATA_EXTRACTED`
  - [ ] Gemini call: normalize title, author, genre
  - [ ] Write back cleaned metadata to `library.books`

**Verify:** Upload a PDF → status transitions `PENDING → PROCESSING → READY`; segments appear in DB with non-null embedding vectors

---

### Phase 4 — Reader + Progress

**Goal:** Users can read a book in-app and their progress is saved.

- [ ] `reader-service`:
  - [ ] Flyway migration: `reader.progress`, `reader.bookmarks`
  - [ ] `GET /api/reader/books/{bookId}/content` — paginated segments
  - [ ] `POST /api/reader/progress` — save progress, emit `READER_PROGRESS_UPDATED`
  - [ ] `GET /api/reader/progress/{userId}/{bookId}` — latest checkpoint
  - [ ] `GET /api/reader/progress/user/{userId}` — all books progress

- [ ] Frontend reader view:
  - [ ] Distraction-free center column
  - [ ] Progress rail at bottom
  - [ ] Bookmark button per page

**Verify:** Read 3 pages → progress saved → refresh page → resumes from correct position

---

### Phase 5 — Activity + Rolling Summary

**Goal:** Track reading sessions and maintain a rolling AI summary per book.

- [ ] `activity-service`:
  - [ ] Flyway migration: `activity.events_daily`
  - [ ] Consume `READER_PROGRESS_UPDATED` → upsert daily activity record
  - [ ] Emit `READER_ACTIVITY_RECORDED`
  - [ ] `GET /api/activity/users/{userId}/events`
  - [ ] `GET /api/activity/books/{bookId}/events`

- [ ] `ai-service` (rolling summary):
  - [ ] Flyway migration: `ai.rolling_summaries`, `ai.prompt_log`
  - [ ] Consume `READER_PROGRESS_UPDATED`
  - [ ] Implement rolling summary logic:
    1. Load existing `rolling_summary` for `user_id + book_id`
    2. Fetch segments after `last_summarized_segment_id`
    3. If no new segments → skip
    4. LLM call: `previous_summary + new_chunks → updated_summary`
    5. If `summary_token_count > 600` → compression step
    6. Store updated summary
  - [ ] `GET /api/ai/summary/{userId}/{bookId}` — return stored rolling summary (no LLM call)

**Verify:** Read 2 chapters → `GET /api/ai/summary/{userId}/{bookId}` returns coherent summary without a live LLM call

---

### Phase 6 — Notifications + Spoiler Emails

**Goal:** Users receive AI-crafted spoiler emails when they go inactive.

- [ ] `notification-service`:
  - [ ] Flyway migration: `notification.preferences`, `notification.delivery_log`
  - [ ] Consume `READER_ACTIVITY_RECORDED`
  - [ ] Check: inactive > threshold AND reminders enabled AND cooldown expired
  - [ ] Emit `NOTIFICATION_SPOILER_REQUESTED`
  - [ ] Consume `NOTIFICATION_SPOILER_GENERATED` → send email via Brevo API
  - [ ] `GET/PUT /api/notifications/preferences/{userId}`
  - [ ] `GET /api/notifications/logs/{userId}`
  - [ ] `POST /api/notifications/spoiler/request` — manual trigger for testing

- [ ] `ai-service` (spoiler):
  - [ ] Consume `NOTIFICATION_SPOILER_REQUESTED`
  - [ ] Load `rolling_summary` (DB, free)
  - [ ] pgvector search: `SELECT * FROM ingestion.book_segments WHERE book_id = ? AND segment_index > {last_read} ORDER BY embedding <-> {query_vector} LIMIT 3`
  - [ ] LLM call: `rolling_summary + top_3_unread_hooks → spoiler teaser`
  - [ ] Emit `NOTIFICATION_SPOILER_GENERATED`

- [ ] Brevo setup:
  - [ ] Create free Brevo account
  - [ ] Set `NOTIFICATION_BREVO_API_KEY` in env
  - [ ] Build spoiler email template (HTML)

**Verify:** Stop reading for configured threshold → receive spoiler email within notification window

---

### Phase 7 — Recommendations

**Goal:** Show ranked book suggestions from user's own library.

- [ ] `recommendation-service`:
  - [ ] Flyway migration: `recommendation.scores`
  - [ ] Consume `READER_PROGRESS_UPDATED`, `READER_ACTIVITY_RECORDED`, `BOOK_METADATA_EXTRACTED`
  - [ ] Scoring signals: engagement duration, genre match, progress velocity, abandonment pattern
  - [ ] `GET /api/recommendations/{userId}` — ranked list with scores

**Verify:** Library with 3+ books → recommendations endpoint returns ranked list

---

### Phase 8 — Public Catalog (Project Gutenberg)

**Goal:** Pre-index 70,000 public domain books for immediate discovery.

- [ ] Write a one-time batch ingestion script:
  ```
  scripts/gutenberg-index.sh
  ```
  - Download Gutenberg catalog metadata (CSV from gutenberg.org)
  - Fetch top N popular books (text format)
  - Process same pipeline as user uploads (chunk → embed → store)
  - Mark `visibility = PUBLIC`, `source = GUTENBERG`

- [ ] `library-service`:
  - [ ] `GET /api/library/catalog/search?q={query}` — semantic vector search on public books
  - [ ] `POST /api/library/catalog/{bookId}/add` — add public book to user's library

- [ ] Frontend:
  - [ ] Browse/search catalog page
  - [ ] "Add to my library" button

**Verify:** Search "treasure island" → correct book returned from pgvector semantic search

---

### Phase 9 — Frontend Polish + Launch Prep

- [ ] Auth page (Google sign-in, minimal split layout)
- [ ] Library dashboard (stats, book cards with progress rings, recommendations)
- [ ] Reader page (distraction-free, bookmarks, progress rail)
- [ ] Upload flow stepper (Upload → Processing → Metadata Review → Ready)
- [ ] Notification preferences page
- [ ] Catalog browse/search page
- [ ] Responsive (desktop + mobile parity)
- [ ] WCAG AA accessibility pass

---

## Running Locally

### Prerequisites

- JDK 21+ (with `javac`, not JRE-only)
- Docker Desktop

### 1. Start infrastructure

```bash
cd backend
docker compose -f infra/docker-compose.local.yml up -d
```

Local services:
| Service | URL |
|---|---|
| PostgreSQL | `localhost:5432` |
| Redpanda (Kafka) | `localhost:19092` |
| Kafka Console UI | http://localhost:8089 |

### 2. Enable pgvector

```bash
docker exec -it humanize-postgres psql -U humanize -d humanize -c "CREATE EXTENSION IF NOT EXISTS vector;"
```

### 3. Configure environment

```bash
cp infra/local-dev.env.example infra/local-dev.env
# Edit infra/local-dev.env with your values (see Environment Variables below)
set -a && source infra/local-dev.env && set +a
```

### 4. Run services

```bash
# All services at once (smoke helper)
./scripts/smoke.sh up

# Or run a specific service
./mvnw -pl services/auth-service -am spring-boot:run

# Check status
./scripts/smoke.sh status

# Run full E2E smoke test
./scripts/e2e-smoke.sh
```

---

## Environment Variables

Copy `infra/local-dev.env.example` → `infra/local-dev.env` and fill in:

| Variable | Description | Example |
|---|---|---|
| `KAFKA_BOOTSTRAP_SERVERS` | Kafka broker address | `localhost:19092` (local), Aiven endpoint (prod) |
| `GOOGLE_CLIENT_ID` | Google OAuth client ID | From Google Cloud Console |
| `AUTH_JWT_SECRET` | Secret for signing JWTs | Any long random string |
| `R2_ACCOUNT_ID` | Cloudflare account ID | From Cloudflare dashboard |
| `R2_ACCESS_KEY_ID` | R2 API token key | From R2 API tokens page |
| `R2_SECRET_ACCESS_KEY` | R2 API token secret | From R2 API tokens page |
| `R2_BUCKET` | R2 bucket name | `humanize-books` |
| `NOTIFICATION_BREVO_API_KEY` | Brevo API key | From Brevo dashboard |
| `AI_PROVIDER` | LLM backend | `gemini` or `heuristic` (local no-cost fallback) |
| `AI_MODEL` | Model name | `gemini-1.5-flash` |
| `GEMINI_API_KEY` | Gemini API key | From Google AI Studio |

Per-service DB vars follow the pattern:
```
{SERVICE}_DB_URL, {SERVICE}_DB_USERNAME, {SERVICE}_DB_PASSWORD
```

Where `{SERVICE}` is: `AUTH`, `LIBRARY`, `INGESTION`, `READER`, `ACTIVITY`, `RECO`, `NOTIFICATION`

---

## API Reference

### Auth Service (:8081)
| Method | Endpoint | Description |
|---|---|---|
| POST | `/api/auth/google/id-token` | Verify Google ID token, return app JWTs |
| POST | `/api/auth/refresh` | Rotate access/refresh token pair |

### Library Service (:8082)
| Method | Endpoint | Description |
|---|---|---|
| POST | `/api/library/books/upload-intent` | Generate R2 pre-signed upload URL |
| POST | `/api/library/books/uploaded` | Confirm upload, emit BOOK_UPLOADED |
| GET | `/api/library/books/user/{userId}` | List user's books |
| GET | `/api/library/catalog/search?q=` | Semantic search public catalog |
| POST | `/api/library/catalog/{bookId}/add` | Add public book to user library |

### Ingestion Service (:8083)
| Method | Endpoint | Description |
|---|---|---|
| GET | `/api/ingestion/books/{bookId}/status` | Current extraction state |

### Reader Service (:8084)
| Method | Endpoint | Description |
|---|---|---|
| GET | `/api/reader/books/{bookId}/content` | Paginated book segments |
| POST | `/api/reader/progress` | Save progress, emit event |
| GET | `/api/reader/progress/{userId}/{bookId}` | Latest progress checkpoint |
| GET | `/api/reader/progress/user/{userId}` | All books' progress for user |

### Activity Service (:8085)
| Method | Endpoint | Description |
|---|---|---|
| GET | `/api/activity/users/{userId}/events` | Reading activity events |
| GET | `/api/activity/books/{bookId}/events` | Per-book activity |

### Recommendation Service (:8086)
| Method | Endpoint | Description |
|---|---|---|
| GET | `/api/recommendations/{userId}` | Ranked book recommendations |

### Notification Service (:8087)
| Method | Endpoint | Description |
|---|---|---|
| GET | `/api/notifications/preferences/{userId}` | Load preferences |
| PUT | `/api/notifications/preferences/{userId}` | Save preferences |
| GET | `/api/notifications/logs/{userId}` | Delivery log |
| POST | `/api/notifications/spoiler/request` | Manual spoiler trigger |

### AI Service (:8088)
| Method | Endpoint | Description |
|---|---|---|
| GET | `/api/ai/summary/{userId}/{bookId}` | Rolling summary (DB read, no LLM call) |

---

## Deployment

### Free-Tier Production Stack

| Component | Service | Cost |
|---|---|---|
| App services | Single VPS (Fly.io / Hetzner / Railway) | \$5–10/mo |
| Kafka | Aiven Free | Free |
| Object storage | Cloudflare R2 | Free (10GB/mo) |
| Email | Brevo Free | Free (300/day) |
| LLM | Gemini Developer API | Free tier |
| Embeddings | Gemini `text-embedding-004` | Free (1500 RPM) |
| DB + Redis | Self-hosted on same VM | Included in VPS |

### Container Strategy (Phase 9)

Each service builds to a Docker image via Spring Boot's built-in `spring-boot:build-image`:

```bash
./mvnw spring-boot:build-image -pl services/auth-service
```

Deploy all 9 images with Docker Compose on your VPS.

### Environment Secrets

Never commit `infra/local-dev.env`. Use your VPS provider's secret management or a `.env` file on the server with restricted permissions (`chmod 600`).

---

## Known Tradeoffs & Future Plans

| Tradeoff | Reason | Future Fix |
|---|---|---|
| Microservices from day 1 | Learning goal — teaches real distributed systems | Can consolidate modules once proven |
| Single Postgres instance | Free-tier cost control | Split to per-service DB when funded |
| Aiven Free Kafka limits | Budget constraint | Upgrade when scaling |
| OCR is CPU-heavy | No GPU available in free tier | Queue-based processing, timeout controls |
| pgvector vs dedicated vector DB | Simplicity + reuse existing Postgres | Migrate to Qdrant if performance demands it |
| Gutenberg only (no copyrighted books) | Legal safety | Public catalog + private uploads covers use case |

---

## Project Structure

```
ReadFlow-AI/
├── README.md                        ← This file
├── backend/
│   ├── pom.xml                      ← Root Maven multi-module
│   ├── mvnw / mvnw.cmd              ← Maven wrapper
│   ├── platform/
│   │   ├── shared-contracts/        ← Event envelopes, type enums, payloads
│   │   └── shared-kafka/            ← Topic constants, DomainEventPublisher
│   ├── services/
│   │   ├── api-gateway/             ← :8080
│   │   ├── auth-service/            ← :8081
│   │   ├── library-service/         ← :8082
│   │   ├── ingestion-service/       ← :8083
│   │   ├── reader-service/          ← :8084
│   │   ├── activity-service/        ← :8085
│   │   ├── recommendation-service/  ← :8086
│   │   ├── notification-service/    ← :8087
│   │   └── ai-service/              ← :8088
│   ├── infra/
│   │   ├── docker-compose.local.yml ← Postgres + Redpanda + Kafka UI
│   │   └── local-dev.env.example    ← All env vars template
│   └── scripts/
│       ├── smoke.sh                 ← One-command dev orchestrator
│       ├── e2e-smoke.sh             ← Full chain E2E test
│       ├── local-infra.sh
│       └── local-services.sh
├── docs/
│   ├── ARCHITECTURE.md              ← Original architecture decisions
│   ├── UI_STYLE.md                  ← Frontend design tokens and rules
│   └── INTELLIJ_LOCAL_JDK_SETUP.md
└── Humanize.ipynb                   ← Prototyping notebook
```

---

*Built with ❤️ as a learning project. Architecture by Antigravity AI.*
