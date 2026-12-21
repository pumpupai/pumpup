import { useRoute } from "wouter";
import { parseObjectId } from "@/common/utils";
import type { ObjectId } from "@/rpc/runtime";

/// The project in the URL (any page under `/projects/:projectId`); null on workspace pages or a malformed id.
export function useUrlProjectId(): ObjectId | null {
  const [, params] = useRoute("/projects/:projectId/*?");
  return parseObjectId(params?.projectId);
}
