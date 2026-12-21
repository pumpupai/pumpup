import { PlatformGraph } from "@platform/PlatformGraph";
import { queryOptions, useQueries } from "@tanstack/react-query";
import { Obsidian } from "react-obsidian";
import { parseObjectId } from "@/common/utils";
import type { ObjectId } from "@/rpc/runtime";
import type { ResolvedUpload } from "@/rpc/types";

/// The project chat's picker: text, PDF and images — a hand-kept mirror of the backend's chat attachment check.
/// Extensions too, since a browser often gives `.md` or `.yaml` no type, which `text/*` then misses.
export const CHAT_ACCEPT = [
  "image/jpeg",
  "image/png",
  "image/gif",
  "image/webp",
  "application/pdf",
  "text/*",
  "application/json",
  "application/yaml",
  "application/xml",
  ".md",
  ".yaml",
  ".yml",
  ".json",
  ".xml",
  ".csv",
].join(",");

/// The BE's upload allowlist — a hand-kept mirror of `ContentTypes.isAllowed` (backend
/// `pumpup.core.upload`): the REST surface has no codegen to share it, and a drift only costs an earlier
/// file-picker filter (the BE still 400s unsupported types).
export const ACCEPT = [
  CHAT_ACCEPT,
  "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
  "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
].join(",");

/// One resolved upload from `GET /rest/uploads/{id}` — a signed read URL (good for 15 min
/// or more) plus the file's content snapshot; `projects.results` sends the same shape over RPC.
export type { ResolvedUpload };

/// The outcome of resolving a set of uploads — the successes, and the ids whose resolve failed (a
/// swept upload, a denied read) so a caller can tell "broken" from "still minting".
export type ResolvedUploads = { resolved: ResolvedUpload[]; failed: ObjectId[] };

/// Resolve upload ids to signed read URLs — one cached query per id (`["upload", id]`), so the run
/// rail, a request brief, and an expanded history row share one fetch per upload. `staleTime` keeps
/// cached URLs inside the 15 min a signed URL is good for without re-minting on every mount/focus.
export function useResolvedUploads(ids: ObjectId[]): ResolvedUploads {
  return useQueries({
    queries: ids.map(uploadQuery),
    combine: (results) => ({
      resolved: results.flatMap((r) => (r.data ? [r.data] : [])),
      failed: ids.filter((_, i) => results[i]?.isError),
    }),
  });
}

/// Inside the 15 min a signed URL is good for.
export const UPLOAD_STALE_TIME = 10 * 60 * 1000;

/// One upload's resolve query, shared by `useResolvedUploads` and the report loader so both use one cache entry.
export function uploadQuery(id: ObjectId) {
  return queryOptions({ queryKey: ["upload", id], queryFn: () => resolveUpload(id), staleTime: UPLOAD_STALE_TIME });
}

/// Resolve one upload id to a signed read URL via the SPA REST surface. Throws on auth failure,
/// non-OK response, or a drifted response shape (the url lands in an <Anchor href>).
async function resolveUpload(id: ObjectId): Promise<ResolvedUpload> {
  const resp = await authedFetch(`/rest/uploads/${id}`);
  if (!resp.ok) {
    throw new Error(`Failed to resolve upload ${id}: ${resp.status}`);
  }
  const raw = (await resp.json()) as Partial<ResolvedUpload>;
  const uploadId = parseObjectId(raw.id);
  if (!uploadId || typeof raw.url !== "string" || typeof raw.contentType !== "string" || typeof raw.size !== "number") {
    throw new Error(`Upload ${id} resolved to an unexpected shape`);
  }
  return { id: uploadId, url: raw.url, contentType: raw.contentType, size: raw.size };
}

/// Upload one file via `POST /rest/uploads` (multipart); returns the upload id, which stays
/// orphaned — and sweepable after a day — until a claim (run event or agent attach) lands.
export async function uploadFile(file: File): Promise<ObjectId> {
  const body = new FormData();
  body.append("file", file);
  const resp = await authedFetch("/rest/uploads", { method: "POST", body });
  if (!resp.ok) {
    throw new Error(`Upload failed (${resp.status}) — check the file type is supported`);
  }
  // Validate rather than cast — a shape drift on the REST wire should throw here, not corrupt an id.
  const { id } = (await resp.json()) as { id?: string };
  const parsed = parseObjectId(id);
  if (!parsed) {
    throw new Error("Upload response carried no valid id");
  }
  return parsed;
}

/// Fetch with the SPA's bearer token — the same token bridge as the RPC runtime. Throws when
/// there's no active session.
async function authedFetch(path: string, init?: RequestInit): Promise<Response> {
  const token = await Obsidian.obtain(PlatformGraph).authService().getAccessToken();
  return fetch(path, { ...init, headers: { Authorization: `Bearer ${token}` } });
}
