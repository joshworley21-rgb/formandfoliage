import { createFileRoute } from "@tanstack/react-router";
import { useRef, useState } from "react";
import { LOGO_URL } from "@/components/Logo";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import { checkEnquiry, type EnquiryErrors } from "@/lib/enquiry-rules";
import { submitEnquiry } from "@/lib/public-api";

export const Route = createFileRoute("/enquire/$key")({
  head: () => ({
    meta: [
      { title: "Garden enquiry — JW Garden Services" },
      {
        name: "description",
        content:
          "Tell JW Garden Services about the work you need — lawns, hedges, borders and garden maintenance in Aylesbury and Bierton.",
      },
      { property: "og:title", content: "Garden enquiry — JW Garden Services" },
      {
        property: "og:description",
        content: "Send your details and a description of the work and we'll be in touch.",
      },
      { property: "og:type", content: "website" },
      { name: "twitter:card", content: "summary_large_image" },
    ],
  }),
  component: EnquiryFormPage,
});

const EMPTY = { name: "", email: "", phone: "", address: "", message: "", website: "" };
const ORDER = ["name", "email", "phone", "address", "message"] as const;

/** A field's error, read out with the field by screen readers. */
function FieldError({ id, message }: { id: string; message?: string | undefined }) {
  if (!message) return null;
  return (
    <p id={id} className="text-sm text-destructive">
      {message}
    </p>
  );
}

function EnquiryFormPage() {
  const { key } = Route.useParams();
  const [form, setForm] = useState(EMPTY);
  const [state, setState] = useState<"idle" | "sending" | "sent">("idle");
  const [error, setError] = useState<string | null>(null);
  const [errors, setErrors] = useState<EnquiryErrors>({});
  const formRef = useRef<HTMLFormElement>(null);

  function update(field: keyof typeof EMPTY, value: string) {
    const next = { ...form, [field]: value };
    setForm(next);
    // Once a problem has been shown, clear it as soon as it's fixed.
    if (Object.keys(errors).length) setErrors(checkEnquiry(next));
  }

  function describedBy(field: keyof EnquiryErrors, hint?: string) {
    return [hint, errors[field] ? `${field}-error` : null].filter(Boolean).join(" ") || undefined;
  }

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    setError(null);
    const found = checkEnquiry(form);
    setErrors(found);
    const first = ORDER.find((field) => found[field]);
    if (first) {
      formRef.current?.querySelector<HTMLElement>(`#${first}`)?.focus();
      return;
    }
    setState("sending");
    try {
      await submitEnquiry({ ...form, key, source: "website form" });
      setState("sent");
      setForm(EMPTY);
      setErrors({});
    } catch (err) {
      setError(err instanceof Error ? err.message : "Could not send your enquiry");
      setState("idle");
    }
  }

  return (
    <main className="mx-auto flex min-h-screen w-full max-w-xl flex-col gap-6 px-5 py-10">
      <div className="flex flex-col items-center gap-3 text-center">
        <img src={LOGO_URL} alt="JW Garden Services logo" className="h-24 w-auto object-contain" />
        <h1 className="font-display text-2xl font-semibold tracking-tight text-foreground">
          Garden enquiry
        </h1>
        <p className="text-sm text-muted-foreground">
          Tell us where you are and what needs doing — we'll come back to you shortly.
        </p>
      </div>

      <Card>
        <CardContent className="py-6">
          {state === "sent" ? (
            <div className="space-y-4 text-center" role="status">
              <p className="text-base font-medium text-foreground">Thanks — enquiry received.</p>
              <p className="text-sm text-muted-foreground">
                We'll be in touch using the details you gave us.
              </p>
              <Button variant="outline" onClick={() => setState("idle")}>
                Send another
              </Button>
            </div>
          ) : (
            <form ref={formRef} className="space-y-4" onSubmit={submit} noValidate>
              <div className="space-y-1.5">
                <Label htmlFor="name">Name</Label>
                <Input
                  id="name"
                  name="name"
                  autoComplete="name"
                  required
                  maxLength={120}
                  value={form.name}
                  aria-invalid={Boolean(errors.name)}
                  aria-describedby={describedBy("name")}
                  onChange={(e) => update("name", e.target.value)}
                />
                <FieldError id="name-error" message={errors.name} />
              </div>

              <fieldset className="space-y-3">
                <legend className="text-sm font-medium text-foreground">How can we reply?</legend>
                <p id="contact-hint" className="text-sm text-muted-foreground">
                  An email address or a phone number — either is fine.
                </p>
                <div className="grid gap-3 sm:grid-cols-2">
                  <div className="space-y-1.5">
                    <Label htmlFor="email">Email</Label>
                    <Input
                      id="email"
                      name="email"
                      type="email"
                      inputMode="email"
                      autoComplete="email"
                      maxLength={255}
                      value={form.email}
                      aria-invalid={Boolean(errors.email)}
                      aria-describedby={describedBy("email", "contact-hint")}
                      onChange={(e) => update("email", e.target.value)}
                    />
                    <FieldError id="email-error" message={errors.email} />
                  </div>
                  <div className="space-y-1.5">
                    <Label htmlFor="phone">Phone number</Label>
                    <Input
                      id="phone"
                      name="phone"
                      type="tel"
                      inputMode="tel"
                      autoComplete="tel"
                      maxLength={40}
                      value={form.phone}
                      aria-invalid={Boolean(errors.phone)}
                      aria-describedby={describedBy("phone", "contact-hint")}
                      onChange={(e) => update("phone", e.target.value)}
                    />
                    <FieldError id="phone-error" message={errors.phone} />
                  </div>
                </div>
              </fieldset>

              <div className="space-y-1.5">
                <Label htmlFor="address">Postcode or town</Label>
                <Input
                  id="address"
                  name="address"
                  autoComplete="postal-code"
                  maxLength={400}
                  placeholder="HP22 5AB"
                  value={form.address}
                  aria-describedby="address-hint"
                  onChange={(e) => update("address", e.target.value)}
                />
                <p id="address-hint" className="text-sm text-muted-foreground">
                  So we can see where you are. We'll ask for the full address when we book.
                </p>
              </div>

              <div className="space-y-1.5">
                <Label htmlFor="message">What would you like done?</Label>
                <Textarea
                  id="message"
                  name="message"
                  rows={5}
                  maxLength={4000}
                  placeholder="Lawn cutting fortnightly, hedge trimmed, borders tidied…"
                  value={form.message}
                  onChange={(e) => update("message", e.target.value)}
                />
              </div>
              <input
                type="text"
                name="website"
                tabIndex={-1}
                autoComplete="off"
                aria-hidden="true"
                className="hidden"
                value={form.website}
                onChange={(e) => setForm({ ...form, website: e.target.value })}
              />
              {error ? (
                <p className="text-sm text-destructive" role="alert">
                  {error}
                </p>
              ) : null}
              <Button type="submit" className="w-full" disabled={state === "sending"}>
                {state === "sending" ? "Sending…" : "Send enquiry"}
              </Button>
            </form>
          )}
        </CardContent>
      </Card>
    </main>
  );
}
