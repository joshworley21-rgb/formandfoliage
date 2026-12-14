import { createFileRoute } from "@tanstack/react-router";
import { useEffect, useState } from "react";
import { invoke } from "@/lib/functions";
import { LOGO_URL } from "@/components/Logo";

export const Route = createFileRoute("/invoice")({
  head: () => ({ meta: [{ title: "Your invoice" }, { name: "robots", content: "noindex" }] }),
  component: InvoiceSummary,
});

type Bill = {
  number: string;
  total: number;
  balance: number;
  issue_date: string;
  due_date: string | null;
};
const gbp = new Intl.NumberFormat("en-GB", { style: "currency", currency: "GBP" });
function InvoiceSummary() {
  const [bill, setBill] = useState<Bill | null>(null);
  const [error, setError] = useState(false);
  useEffect(() => {
    let active = true;
    function load() {
      const key = window.location.hash.slice(1);
      setBill(null);
      setError(false);
      invoke<Bill>("public-invoice", { key })
        .then((data) => {
          if (active && key === window.location.hash.slice(1)) setBill(data);
        })
        .catch(() => {
          if (active && key === window.location.hash.slice(1)) setError(true);
        });
    }
    load();
    window.addEventListener("hashchange", load);
    return () => {
      active = false;
      window.removeEventListener("hashchange", load);
    };
  }, []);
  return (
    <main className="min-h-screen bg-stone-100 px-5 py-16 text-green-950">
      <article className="mx-auto max-w-md rounded-3xl bg-white p-8 shadow-sm" aria-live="polite">
        <img className="mb-8 h-14 max-w-full object-contain" alt="Garden services" src={LOGO_URL} />
        {bill ? (
          <>
            <h1 className="text-xl font-semibold">Invoice {bill.number}</h1>
            <p className="mt-2 text-sm">Issued {bill.issue_date}</p>
            <p className="mt-8 text-sm">{bill.balance === 0 ? "Paid in full" : "Balance due"}</p>
            <p className="my-2 text-4xl font-semibold">{gbp.format(bill.balance)}</p>
            {bill.balance > 0 && bill.due_date && <p>Due {bill.due_date}</p>}
            <p className="mt-8 border-t pt-4">Invoice total {gbp.format(bill.total)}</p>
            <p>Received {gbp.format(bill.total - bill.balance)}</p>
          </>
        ) : (
          <p>
            {error
              ? "Unable to open this invoice. Check your connection or request a new link."
              : "Loading invoice…"}
          </p>
        )}
      </article>
    </main>
  );
}
