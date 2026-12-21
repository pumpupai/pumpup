# File upload

Files go through the server to one GCS bucket and are referenced everywhere by their upload id. Code: `pumpup.core.upload` (`UploadService`, `UploadExtractionService`), `pumpup.domain.data` (`Upload`, `UploadClaimService`), `pumpup.infra.blob.GcsObjectStore`, `pumpup.io.rest.UploadController`.

## Model

- **`Upload`** is storage only: content type, size, checksum, `objectKey`, the extracted-text sibling, and its `owner`: what claimed it, or null while unclaimed. It holds no label.
- **An attachment is `{uploadId, label}`** in a run's input, working or output files, or on `Agent.files`. The label is the file's name there: a plain file name, set at attach. A list is keyed by label, so a file attached under an existing label replaces it and the old upload is released. Working and output share one name space (`data-event-design.md`).
- **Two different things are called attachments**:
  - `add_files` changes the run: it adds named files to working or output. It rides an `action` event; a human's `FileField` answers add to working. Input files are claimed by `run_created`.
  - A request's payload `attachments` is a display reference: a list of upload ids the human should see. It claims nothing, and an id that is not on the run is refused.
- **Uploaded files only.** An external URL is not an attachment; an agent writes links inline in markdown.
- Attachment refs never go in a data bag, and a `objectKey` or URL is never stored outside the `Upload` document.

## Flow

1. **Upload** — `POST /rest/uploads` (multipart, SPA auth chain). The content type and size are checked against the allowlist (`ContentTypes`: any text type, JSON and any `+json` type (the report type, `reports.md`), YAML, XML, PDF, images, docx, xlsx, Parquet; an image whose bytes are another type is refused) and the size cap (`app.upload`, 50 MB), the part is streamed to GCS at `{yyyy}/{mm}/{dd}/{uuid}`, text is extracted, and the `Upload` document is inserted with an `expiresAt` 24 hours ahead.
2. **Attach** — inside the event's transaction: add to the run's list, record on the event, and claim each upload (clear `expiresAt`, set `owner`). An unknown, foreign or already-claimed upload rolls the event back. An upload has one owner: a run (with the event), an agent, a project, or a project's chat (an attachment, `assistant.md`) (`Upload.Owner`, a sealed type stored with its class).
3. **Read** — `GET /rest/uploads/{id}` returns a signed URL; the SPA joins the label from the run. The assistant's `getRun` and `getRequest` resolve their files in one batch (`UploadService.resolveAll`). A URL is signed for twice `read-url-ttl` and cached for `read-url-ttl` by `objectKey`, so a returned link has 15 minutes or more left and repeat reads do not sign again (in production each signing is one IAM network call). The GET requires membership of the project the file is attached to (`ProjectAccess`, one switch on `owner`); a file not attached yet is refused to everyone.
4. **Copy** — `UploadService.copyAttachments` copies uploads in GCS, server side, with the extracted sibling, and inserts unclaimed copies under the same labels. A copy keeps the checksum. A run that waited for runs claims copies of their output files (`run-orchestration.md`).
5. **Release** — an agent or project file detach, a project delete, a same-label replace or an output `remove_files`, deleting a run (its files and its copies of waited-for runs' files), or compaction covering an assistant message (its attachments) clears the claim and restarts the 24-hour clock. A move between working and output keeps the claim. Input and working files cannot be removed.
6. **Sweep** — hourly (`Tasks.sweepOrphanUploads`). It deletes the extracted sibling, the blob, then the document, for every upload past `expiresAt`.

Writers: the SPA (`agents.attachFiles`, `projects.attachFiles`, `runs.create` input files, a `FileField` answer on `hitl.provide`), the agent's `attachFiles` tool (`hosted-agent.md`), the assistant's project, agent and text tools, `startRun`, which stores each file as a `text/plain` upload, the multipart trigger webhook and the public form page (`triggers.md`).

## Text extraction

`UploadExtractionService` runs inside `store`, before the insert. Plain text, JSON and YAML are skipped (the bytes are the text). xlsx becomes one CSV section per sheet, Parquet its row count and schema (Hardwood reads the footer), an image becomes its metadata lines (no OCR), everything else goes through Tika, which also gives a PDF's `pageCount`. The result is a sibling object `{objectKey}.txt`. A failed extraction sets `extractionError` and the upload is still usable.

The agent reads the raw files under `input/`, `working/`, `output/`, `agent/` and `project/`, the text under `extracted/`, and PDFs and images natively (`hosted-agent.md`).

## Decisions

- **Through the server, not a signed-URL upload.** The write path is behind `UploadService`, so it can change later without touching a contract.
- **Synchronous extraction** — one writer, no pending state, and the agent's workspace has the text on the next turn.
- **Extraction, not RAG** — no chunks, embeddings or vector store until a corpus is too big for the context.
- **An app-side sweep, not a bucket lifecycle rule or a Mongo TTL index.** There is one bucket with no staging prefix, so a lifecycle rule would delete attached files; a TTL index would delete the document and leave the blob.
- **Per-tenant GCS bucket.** Each tenant pod has its own GCS bucket, and `ProjectAccess` gates every signed URL.
- **Bucket CORS allows GET and HEAD from any origin**, for the report renderer's `fetch`. The signed URL is the credential, so a narrower origin list adds nothing.
- Originals are stored as they are: no resize or transcode.
- Cloud Armor exempts `/rest/uploads` from its content rules.
- The local profile pins `spring.cloud.gcp.project-id`. Without it the bucket lookup uses the developer's gcloud project and the first upload fails.

The content type comes from the file name when it has a known extension (`ContentTypes`); otherwise it is the one the client declares.
