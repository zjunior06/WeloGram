import { httpActionGeneric, httpRouter, makeFunctionReference } from "convex/server";
import type { GenericId } from "convex/values";

const http = httpRouter();
const maxBytes = 18 * 1024 * 1024;
const publishMedia = makeFunctionReference<"mutation", {
  body: string;
  id: GenericId<"_storage">;
  kind: "image" | "video";
}, GenericId<"posts">>("social:publishMedia");

const mediaTypes = new Map<string, { kind: "image" | "video"; offset: number; signature: number[] }>([
  ["image/jpeg", { kind: "image", offset: 0, signature: [255, 216, 255] }],
  ["image/png", { kind: "image", offset: 0, signature: [137, 80, 78, 71, 13, 10, 26, 10] }],
  ["image/gif", { kind: "image", offset: 0, signature: [71, 73, 70, 56] }],
  ["image/webp", { kind: "image", offset: 8, signature: [87, 69, 66, 80] }],
  ["video/mp4", { kind: "video", offset: 4, signature: [102, 116, 121, 112] }],
  ["video/webm", { kind: "video", offset: 0, signature: [26, 69, 223, 163] }],
]);

http.route({
  path: "/feed/media",
  method: "POST",
  handler: httpActionGeneric(async (ctx, request) => {
    const identity = await ctx.auth.getUserIdentity();
    if (identity?.issuer !== "https://oauth.telegram.org") return new Response(null, { status: 401 });

    const type = request.headers.get("content-type") ?? "";
    const media = mediaTypes.get(type);
    if (!media) return new Response(null, { status: 415 });
    const payload = await request.arrayBuffer();
    if (payload.byteLength < 5 || payload.byteLength > maxBytes + 8004) return new Response(null, { status: 413 });
    const captionLength = new DataView(payload).getUint32(0);
    const mediaStart = 4 + captionLength;
    if (captionLength > 8000 || mediaStart >= payload.byteLength || payload.byteLength - mediaStart > maxBytes) {
      return new Response(null, { status: 400 });
    }
    const bytes = new Uint8Array(payload, mediaStart);
    if (!media.signature.every((byte, index) => bytes[index + media.offset] === byte)) {
      return new Response(null, { status: 415 });
    }
    const body = new TextDecoder().decode(new Uint8Array(payload, 4, captionLength));
    if (body.length > 2000) return new Response(null, { status: 400 });
    const id = await ctx.storage.store(new Blob([bytes], { type }));
    try {
      const value = await ctx.runMutation(publishMedia, { id, body, kind: media.kind });
      return Response.json({ status: "success", value });
    } catch (error) {
      await ctx.storage.delete(id);
      throw error;
    }
  }),
});

export default http;
