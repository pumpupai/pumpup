import type { ObjectId } from "@/rpc/runtime";
import { clearDraft, readDraft, saveDraft } from "./requestDrafts";

const A = "0123456789abcdef01234567" as ObjectId;
const B = "fedcba9876543210fedcba98" as ObjectId;

describe("requestDrafts", () => {
  afterEach(() => {
    clearDraft(A);
    clearDraft(B);
  });

  it("has no draft for a request nobody has typed into", () => {
    expect(readDraft(A)).toBeUndefined();
  });

  it("keeps the values and the note as separate changes arrive", () => {
    saveDraft(A, { note: "check the invoice" });
    saveDraft(A, { values: { amount: 12 } });
    expect(readDraft(A)).toEqual({ values: { amount: 12 }, note: "check the invoice" });
  });

  it("keeps each request's draft apart", () => {
    saveDraft(A, { note: "a" });
    saveDraft(B, { note: "b" });
    expect(readDraft(A)?.note).toBe("a");
    expect(readDraft(B)?.note).toBe("b");
  });

  it("drops the draft once the answer is sent", () => {
    saveDraft(A, { note: "sent" });
    clearDraft(A);
    expect(readDraft(A)).toBeUndefined();
  });
});
