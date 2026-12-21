import { describe, expect, it } from "vitest";
import { mkPushSupport, mkTokens } from "@/infra/push";

describe("mkPushSupport", () => {
  it("is supported wherever the push APIs exist, iOS standalone included", () => {
    expect(mkPushSupport(true, true, true)).toBe("supported");
    expect(mkPushSupport(false, false, true)).toBe("supported");
  });

  it("needs the Home Screen app on iOS in a tab", () => {
    expect(mkPushSupport(true, false, false)).toBe("needsInstall");
  });

  it("is unsupported elsewhere without the APIs", () => {
    expect(mkPushSupport(true, true, false)).toBe("unsupported");
    expect(mkPushSupport(false, false, false)).toBe("unsupported");
  });
});

describe("mkTokens", () => {
  it("adds a new token once", () => {
    expect(mkTokens(["a"], "b")).toEqual(["a", "b"]);
    expect(mkTokens(["a", "b"], "b")).toEqual(["a", "b"]);
  });

  it("removes a token and keeps the other browsers'", () => {
    expect(mkTokens(["a", "b", "c"], undefined, "b")).toEqual(["a", "c"]);
  });

  it("swaps a rotated token", () => {
    expect(mkTokens(["a", "old"], "new", "old")).toEqual(["a", "new"]);
  });

  it("keeps a token that is removed and added at once", () => {
    expect(mkTokens(["a", "b"], "b", "b")).toEqual(["a", "b"]);
  });
});
