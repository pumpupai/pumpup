import dayjs from "dayjs";
import { RpcError } from "@/rpc/runtime";

/// Runs a project create under `base`, or, when the server refuses it as taken (409), under `base` plus the time.
export async function createWithFreeName<T>(base: string, create: (name: string) => Promise<T>): Promise<T> {
  try {
    return await create(base);
  } catch (e) {
    if (!(e instanceof RpcError && e.status === 409)) {
      throw e;
    }
    return create(`${base} ${dayjs().format("D MMM HH:mm")}`);
  }
}
