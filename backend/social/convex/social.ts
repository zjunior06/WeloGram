import {
  internalMutationGeneric,
  mutationGeneric,
  paginationOptsValidator,
  queryGeneric,
  type DataModelFromSchemaDefinition,
  type DocumentByName,
  type GenericMutationCtx,
  type GenericQueryCtx,
  type MutationBuilder,
  type QueryBuilder,
} from "convex/server";
import { ConvexError, v } from "convex/values";
import schema from "./schema";

type DataModel = DataModelFromSchemaDefinition<typeof schema>;
type MutationCtx = GenericMutationCtx<DataModel>;
type QueryCtx = GenericQueryCtx<DataModel>;
type Post = DocumentByName<DataModel, "posts">;
const mutation: MutationBuilder<DataModel, "public"> = mutationGeneric;
const internalMutation: MutationBuilder<DataModel, "internal"> = internalMutationGeneric;
const query: QueryBuilder<DataModel, "public"> = queryGeneric;

async function getAuthor(ctx: MutationCtx | QueryCtx) {
  const user = await ctx.auth.getUserIdentity();
  if (!user || user.issuer !== "https://oauth.telegram.org") {
    throw new ConvexError("TELEGRAM_LOGIN_REQUIRED");
  }
  const name = user.name?.trim().slice(0, 100) || "Usuário do Telegram";
  const username = user.preferredUsername;
  const idClaim = user["id"];
  const telegramId = typeof idClaim === "number" && Number.isSafeInteger(idClaim) ? String(idClaim) : idClaim;
  return {
    owner: user.tokenIdentifier,
    author: {
      name,
      ...(username && /^[A-Za-z][A-Za-z0-9_]{0,31}$/.test(username) ? { username } : {}),
      ...(typeof telegramId === "string" && /^[1-9][0-9]{0,18}$/.test(telegramId) ? { telegramId } : {}),
    },
  };
}

function text(value: string, max: number) {
  const body = value.trim();
  if (!body || body.length > max) {
    throw new ConvexError("INVALID_TEXT_LENGTH");
  }
  return body;
}

function pageSize(options: { numItems: number; cursor: string | null }) {
  return { ...options, numItems: Math.max(1, Math.min(30, Math.floor(options.numItems))) };
}

async function publicPost(ctx: QueryCtx, post: Post, owner?: string) {
  const mediaUrl = post.media ? await ctx.storage.getUrl(post.media.id) : null;
  const reaction = owner && post.reactions ? await ctx.db.query("reactions").withIndex("by_post_owner", q =>
    q.eq("postId", post._id).eq("owner", owner)).unique() : null;
  return {
    id: post._id,
    createdAt: post._creationTime,
    author: post.author,
    kind: post.kind,
    body: post.body,
    media: mediaUrl && post.media ? { url: mediaUrl, kind: post.media.kind } : null,
    reactions: post.reactions ?? [],
    myReaction: reaction?.emoji ?? null,
    isMine: owner !== undefined && post.owner === owner,
  };
}

async function limitPostRate(ctx: MutationCtx, owner: string) {
  const previous = await ctx.db.query("posts").withIndex("by_owner", q => q.eq("owner", owner)).order("desc").first();
  if (previous && Date.now() - previous._creationTime < 5000) {
    throw new ConvexError("POST_RATE_LIMIT");
  }
}

export const viewer = query({
  args: {},
  handler: async (ctx) => (await getAuthor(ctx)).author,
});

export const list = query({
  args: { paginationOpts: paginationOptsValidator },
  handler: async (ctx, args) => {
    const owner = (await ctx.auth.getUserIdentity())?.tokenIdentifier;
    const result = await ctx.db.query("posts").withIndex("by_status", q => q.eq("status", "visible"))
      .order("desc").paginate(pageSize(args.paginationOpts));
    const page = await Promise.all(result.page.map(async post => {
      const original = post.referenceId ? await ctx.db.get("posts", post.referenceId) : null;
      return { ...await publicPost(ctx, post, owner), original: original?.status === "visible" ? await publicPost(ctx, original) : null };
    }));
    return { ...result, page };
  },
});

export const publish = mutation({
  args: { body: v.string() },
  handler: async (ctx, args) => {
    const author = await getAuthor(ctx);
    const body = text(args.body, 2000);
    await limitPostRate(ctx, author.owner);
    return ctx.db.insert("posts", { ...author, kind: "post", status: "visible", body });
  },
});

export const publishMedia = internalMutation({
  args: {
    body: v.string(),
    id: v.id("_storage"),
    kind: v.union(v.literal("image"), v.literal("video")),
  },
  handler: async (ctx, args) => {
    const author = await getAuthor(ctx);
    const body = args.body.trim();
    if (body.length > 2000) throw new ConvexError("INVALID_TEXT_LENGTH");
    await limitPostRate(ctx, author.owner);
    return ctx.db.insert("posts", {
      ...author, kind: "post", status: "visible", ...(body ? { body } : {}),
      media: { id: args.id, kind: args.kind },
    });
  },
});

const supportedReactions = new Set(["❤️", "👍", "🔥", "🥰", "👏", "😁", "🤔", "😱", "😢", "🎉"]);

export const react = mutation({
  args: { postId: v.id("posts"), emoji: v.union(v.string(), v.null()) },
  handler: async (ctx, args) => {
    const { owner } = await getAuthor(ctx);
    if (args.emoji !== null && !supportedReactions.has(args.emoji)) throw new ConvexError("INVALID_REACTION");
    const post = await ctx.db.get("posts", args.postId);
    if (!post || post.status !== "visible") throw new ConvexError("POST_UNAVAILABLE");
    const existing = await ctx.db.query("reactions").withIndex("by_post_owner", q =>
      q.eq("postId", args.postId).eq("owner", owner)).unique();
    if ((existing?.emoji ?? null) === args.emoji) return { reactions: post.reactions ?? [], myReaction: args.emoji };
    const counts = new Map(post.reactions?.map(reaction => [reaction.emoji, reaction.count]));
    if (existing) {
      const total = (counts.get(existing.emoji) ?? 1) - 1;
      if (total === 0) counts.delete(existing.emoji);
      else counts.set(existing.emoji, total);
    }
    if (args.emoji !== null) {
      counts.set(args.emoji, (counts.get(args.emoji) ?? 0) + 1);
      if (existing) await ctx.db.patch("reactions", existing._id, { emoji: args.emoji });
      else await ctx.db.insert("reactions", { postId: args.postId, owner, emoji: args.emoji });
    } else if (existing) {
      await ctx.db.delete("reactions", existing._id);
    }
    const reactions = Array.from(counts, ([emoji, count]) => ({ emoji, count }));
    await ctx.db.patch("posts", post._id, { reactions });
    return { reactions, myReaction: args.emoji };
  },
});

export const repost = mutation({
  args: { postId: v.id("posts"), comment: v.optional(v.string()) },
  handler: async (ctx, args) => {
    const author = await getAuthor(ctx);
    let original = await ctx.db.get("posts", args.postId);
    if (original?.status === "visible" && original.kind === "repost" && original.referenceId) {
      original = await ctx.db.get("posts", original.referenceId);
    }
    if (!original || original.status !== "visible") throw new ConvexError("POST_UNAVAILABLE");
    const referenceId = original._id;
    const body = args.comment === undefined ? undefined : text(args.comment, 1000);
    if (body === undefined) {
      const existing = await ctx.db.query("posts").withIndex("by_repost", q =>
        q.eq("owner", author.owner).eq("kind", "repost").eq("referenceId", referenceId).eq("status", "visible")).first();
      if (existing) return existing._id;
    }
    await limitPostRate(ctx, author.owner);
    return ctx.db.insert("posts", { ...author, kind: body === undefined ? "repost" : "quote",
      status: "visible", referenceId, ...(body === undefined ? {} : { body }) });
  },
});

export const comments = query({
  args: { postId: v.id("posts"), paginationOpts: paginationOptsValidator },
  handler: async (ctx, args) => {
    const post = await ctx.db.get("posts", args.postId);
    if (!post || post.status !== "visible") throw new ConvexError("POST_UNAVAILABLE");
    const result = await ctx.db.query("comments").withIndex("by_post", q =>
      q.eq("postId", args.postId).eq("status", "visible")).paginate(pageSize(args.paginationOpts));
    return { ...result, page: result.page.map(comment => ({
      id: comment._id, createdAt: comment._creationTime, author: comment.author, body: comment.body,
    })) };
  },
});

export const comment = mutation({
  args: { postId: v.id("posts"), body: v.string() },
  handler: async (ctx, args) => {
    const author = await getAuthor(ctx);
    const body = text(args.body, 1000);
    const post = await ctx.db.get("posts", args.postId);
    if (!post || post.status !== "visible") throw new ConvexError("POST_UNAVAILABLE");
    const previous = await ctx.db.query("comments").withIndex("by_owner", q =>
      q.eq("owner", author.owner)).order("desc").first();
    if (previous && Date.now() - previous._creationTime < 2000) throw new ConvexError("COMMENT_RATE_LIMIT");
    return ctx.db.insert("comments", { ...author, postId: args.postId, status: "visible", body });
  },
});

export const removePost = mutation({
  args: { postId: v.id("posts") },
  handler: async (ctx, args) => {
    const { owner } = await getAuthor(ctx);
    const original = await ctx.db.get("posts", args.postId);
    if (!original || original.owner !== owner) throw new ConvexError("POST_UNAVAILABLE");
    if (original.media) await ctx.storage.delete(original.media.id);
    await ctx.db.patch("posts", args.postId, { status: "deleted", media: undefined });
  },
});

export const removeComment = mutation({
  args: { commentId: v.id("comments") },
  handler: async (ctx, args) => {
    const { owner } = await getAuthor(ctx);
    const original = await ctx.db.get("comments", args.commentId);
    if (!original || original.owner !== owner) throw new ConvexError("COMMENT_UNAVAILABLE");
    await ctx.db.patch("comments", args.commentId, { status: "deleted" });
  },
});

export const report = mutation({
  args: { postId: v.id("posts"), commentId: v.optional(v.id("comments")), reason: v.string() },
  handler: async (ctx, args) => {
    const { owner: reporter } = await getAuthor(ctx);
    const post = await ctx.db.get("posts", args.postId);
    if (!post || post.status !== "visible") throw new ConvexError("POST_UNAVAILABLE");
    if (args.commentId) {
      const comment = await ctx.db.get("comments", args.commentId);
      if (!comment || comment.status !== "visible" || comment.postId !== args.postId) {
        throw new ConvexError("COMMENT_UNAVAILABLE");
      }
    }
    const existing = await ctx.db.query("reports").withIndex("by_reporter_target", q =>
      q.eq("reporter", reporter).eq("postId", args.postId).eq("commentId", args.commentId)).first();
    if (existing) return null;
    await ctx.db.insert("reports", { ...args, reporter, reason: text(args.reason, 300) });
    return null;
  },
});
