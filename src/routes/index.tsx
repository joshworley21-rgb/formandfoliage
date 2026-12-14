import { createFileRoute } from "@tanstack/react-router";
import { LOGO_URL } from "@/components/Logo";

export const Route = createFileRoute("/")({
  head: () => ({
    meta: [
      { title: "JW Garden Services" },
      {
        name: "description",
        content: "Garden maintenance by JW Garden Services.",
      },
      { property: "og:title", content: "JW Garden Services" },
      {
        property: "og:description",
        content: "Garden maintenance by JW Garden Services.",
      },
      { property: "og:type", content: "website" },
      { name: "twitter:card", content: "summary_large_image" },
    ],
  }),
  component: Landing,
});

export function Landing() {
  return (
    <main className="flex min-h-screen flex-col items-center justify-center gap-10 bg-background px-6 py-12">
      <div className="flex flex-col items-center gap-6">
        <img
          src={LOGO_URL}
          alt="JW Garden Services logo"
          className="h-40 w-auto object-contain"
          width={160}
          height={160}
        />
        <h1 className="text-center font-display text-2xl font-semibold tracking-tight text-foreground">
          JW Garden Services
        </h1>
      </div>

      <p className="max-w-sm text-center text-sm text-muted-foreground">
        Garden maintenance. If you were sent a quote, open the link in your email.
      </p>
    </main>
  );
}
