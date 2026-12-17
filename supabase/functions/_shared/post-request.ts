// Fern writes a batch of social posts once a week (Thursdays, from the week's
// visits). Outside that, posts are only written when the owner asks for them,
// so a chat about a hedge doesn't come back with three Instagram captions.

const ASKS_FOR_POSTS =
  /\b(posts?|posting|caption|captions|instagram|insta|facebook|fb|socials?|social media|hashtags?|tiktok|google business|reel|reels|share (?:this|it|that|some)|something to share)\b/i;

/** Whether the owner's message asks for social posts (or talks about them). */
export function askedForPosts(text: string | null | undefined): boolean {
  return ASKS_FOR_POSTS.test(String(text ?? ""));
}
