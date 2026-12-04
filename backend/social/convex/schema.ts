import { defineSchema, defineTable } from "convex/server";
import { v } from "convex/values";

export const status = v.union(v.literal("visible"), v.literal("deleted"));
export const postKind = v.union(v.literal("post"), v.literal("repost"), v.literal("quote"));
export const publicAuthor = v.object({
  name: v.string(),
  username: v.optional(v.string()),
  telegramId: v.optional(v.string()),
});

export default defineSchema({
  posts: defineTable({
    author: publicAuthor,
    owner: v.string(),
    kind: postKind,
    status,
    body: v.optional(v.string()),
    referenceId: v.optional(v.id("posts")),
    media: v.optional(v.object({ id: v.id("_storage"), kind: v.union(v.literal("image"), v.literal("video")) })),
    reactions: v.optional(v.array(v.object({ emoji: v.string(), count: v.number() }))),
  }).index("by_status", ["status"])
    .index("by_owner", ["owner"])
    .index("by_repost", ["owner", "kind", "referenceId", "status"]),
  reactions: defineTable({
    postId: v.id("posts"),
    owner: v.string(),
    emoji: v.string(),
  }).index("by_post_owner", ["postId", "owner"]),
  comments: defineTable({
    postId: v.id("posts"),
    author: publicAuthor,
    owner: v.string(),
    status,
    body: v.string(),
  }).index("by_post", ["postId", "status"])
    .index("by_owner", ["owner"]),
  reports: defineTable({
    reporter: v.string(),
    postId: v.id("posts"),
    commentId: v.optional(v.id("comments")),
    reason: v.string(),
  }).index("by_reporter_target", ["reporter", "postId", "commentId"]),
});
