// The figures the team quotes to the owner as fact. A wrong total here is said
// out loud, confidently, by Basil.
import { describe, expect, test } from "bun:test";
import {
  cashFlow,
  clientReturns,
  dayPlan,
  keywords,
  moneySummary,
  monthlyRunningCosts,
  paymentDiscrepancies,
  priceCheck,
  moneyIn,
  quoteChances,
  rebookingOpportunities,
  type ClientRow,
  type CostRow,
  type InvoiceRow,
  type QuoteRow,
  type VisitRow,
} from "./insights.ts";

const TODAY = "2026-12-15";

const clients: ClientRow[] = [
  {
    id: "a",
    name: "Mrs Patel",
    billing_mode: "hourly",
    hourly_rate: 30,
    fixed_price: 0,
    active: true,
  },
  {
    id: "b",
    name: "Holly Lodge",
    billing_mode: "fixed",
    fixed_price: 60,
    hourly_rate: 0,
    active: true,
  },
  {
    id: "c",
    name: "Tom Harris",
    billing_mode: "hourly",
    hourly_rate: 32,
    fixed_price: 0,
    active: true,
  },
  {
    id: "d",
    name: "Old client",
    billing_mode: "hourly",
    hourly_rate: 20,
    fixed_price: 0,
    active: false,
  },
];

function visit(over: Partial<VisitRow>): VisitRow {
  return {
    client_id: "a",
    visit_date: "2026-12-01",
    hours: 2,
    amount: 60,
    materials_cost: 0,
    billed: true,
    missed: false,
    description: "Lawn mowing",
    ...over,
  };
}

function invoice(over: Partial<InvoiceRow>): InvoiceRow {
  return {
    id: "i1",
    client_id: "a",
    number: "JW-1",
    issue_date: "2026-11-01",
    due_date: "2026-11-15",
    total: 100,
    received: 0,
    status: "sent",
    paid_at: null,
    ...over,
  };
}

describe("money", () => {
  test("running costs become a monthly figure; one-offs are not recurring", () => {
    const costs: CostRow[] = [
      { name: "Van", amount: 300, frequency: "monthly" },
      { name: "Insurance", amount: 600, frequency: "annual" },
      { name: "Phone", amount: 10, frequency: "weekly" },
      { name: "Strimmer", amount: 250, frequency: "one_off", spent_on: "2026-12-03" },
    ];
    // 300 + 50 + 10*52/12 = 393.33
    expect(monthlyRunningCosts(costs)).toBe(393.33);
  });

  test("outstanding counts what is left after part payments; overdue is past its due date", () => {
    const summary = moneySummary({
      today: TODAY,
      clients,
      costs: [],
      visits: [],
      invoices: [
        invoice({ id: "1", number: "JW-1", total: 100, received: 40, due_date: "2026-12-01" }),
        invoice({ id: "2", number: "JW-2", total: 250, due_date: "2026-12-30" }),
        invoice({ id: "3", number: "JW-3", total: 80, status: "paid", paid_at: "2026-12-02" }),
        invoice({ id: "4", number: "JW-4", total: 70, status: "draft" }),
      ],
    });
    expect(summary.outstanding).toBe(310);
    expect(summary.outstandingCount).toBe(2);
    expect(summary.overdue).toBe(60);
    expect(summary.overdueInvoices).toEqual([
      { number: "JW-1", client: "Mrs Patel", balance: 60, daysOverdue: 14 },
    ]);
  });

  test("unbilled work skips missed and billed visits", () => {
    const summary = moneySummary({
      today: TODAY,
      clients,
      costs: [],
      invoices: [],
      visits: [
        visit({ billed: false, amount: 90 }),
        visit({ billed: false, amount: 45, missed: true }),
        visit({ billed: true, amount: 300 }),
      ],
    });
    expect(summary.unbilled).toBe(90);
    expect(summary.unbilledVisits).toBe(1);
  });

  test("the month's profit takes off materials, running costs, one-offs and labour", () => {
    const summary = moneySummary({
      today: TODAY,
      clients,
      labourRate: 10,
      costs: [
        { name: "Van", amount: 300, frequency: "monthly" },
        { name: "Strimmer", amount: 250, frequency: "one_off", spent_on: "2026-12-03" },
      ],
      invoices: [invoice({ status: "paid", total: 500, paid_at: "2026-12-05T10:00:00Z" })],
      visits: [
        visit({ amount: 1000, materials_cost: 100, hours: 20 }),
        visit({ amount: 400, visit_date: "2026-11-20", hours: 8 }),
      ],
    });
    expect(summary.thisMonth).toEqual({
      month: "2026-12",
      workDone: 1000,
      materials: 100,
      runningCosts: 550,
      labour: 200,
      profit: 150,
      paidIn: 500,
      hours: 20,
    });
    expect(summary.lastMonth.workDone).toBe(400);
    expect(summary.lastMonth.runningCosts).toBe(300);
  });
});

describe("cash flow", () => {
  test("money due, unbilled work and booked jobs, less costs; overdue kept apart", () => {
    const flow = cashFlow({
      today: TODAY,
      days: 28,
      clients,
      costs: [{ name: "Van", amount: 365, frequency: "annual" }],
      visits: [visit({ billed: false, amount: 90 })],
      invoices: [
        invoice({ id: "1", total: 100, due_date: "2026-12-01" }),
        invoice({ id: "2", total: 200, due_date: "2026-12-20" }),
        invoice({ id: "3", total: 999, due_date: "2027-03-01" }),
      ],
      jobs: [
        {
          client_id: "a",
          starts_at: "2026-12-16T09:00:00Z",
          duration_minutes: 90,
          status: "scheduled",
        },
        {
          client_id: "b",
          starts_at: "2026-12-17T09:00:00Z",
          duration_minutes: 30,
          status: "scheduled",
        },
        {
          client_id: "a",
          starts_at: "2026-12-18T09:00:00Z",
          duration_minutes: 60,
          status: "cancelled",
        },
        {
          client_id: "a",
          starts_at: "2027-02-01T09:00:00Z",
          duration_minutes: 60,
          status: "scheduled",
        },
      ],
    });
    expect(flow.overdue).toBe(100);
    expect(flow.dueIn).toBe(200);
    expect(flow.unbilled).toBe(90);
    expect(flow.bookedJobs).toBe(2);
    expect(flow.bookedWork).toBe(105); // 1.5h at £30 + fixed £60
    expect(flow.costs).toBe(28);
    expect(flow.likelyNet).toBe(367);
  });
});

describe("payments that don't add up", () => {
  test("underpaid, marked paid short, and a bank payment that matches an unpaid invoice", () => {
    const found = paymentDiscrepancies({
      today: TODAY,
      clients,
      invoices: [
        invoice({
          id: "1",
          number: "JW-1",
          total: 120,
          status: "paid",
          paid_at: "2026-12-01",
          received: 120,
        }),
        invoice({
          id: "2",
          number: "JW-2",
          total: 80,
          status: "paid",
          paid_at: "2026-12-01",
          received: 60,
        }),
        invoice({ id: "3", number: "JW-3", total: 95.5, status: "sent" }),
      ],
      bank: [
        {
          posted_at: "2026-12-01T00:00:00Z",
          amount: 100,
          counterparty: "PATEL",
          description: null,
          invoice_id: "1",
          ignored: false,
        },
        {
          posted_at: "2026-12-10T00:00:00Z",
          amount: 95.5,
          counterparty: "HARRIS T",
          description: null,
          invoice_id: null,
          ignored: false,
        },
        {
          posted_at: "2026-12-10T00:00:00Z",
          amount: 95.5,
          counterparty: "IGNORED",
          description: null,
          invoice_id: null,
          ignored: true,
        },
        {
          posted_at: "2026-12-11T00:00:00Z",
          amount: -40,
          counterparty: "FUEL",
          description: null,
          invoice_id: null,
          ignored: false,
        },
      ],
    });
    expect(found.map((d) => [d.kind, d.amount])).toEqual([
      ["underpaid", 20],
      ["marked paid but short", 20],
      ["payment not marked", 95.5],
    ]);
  });
});

describe("client returns", () => {
  test("earned per hour after materials; target is the middle hourly rate of active clients", () => {
    const result = clientReturns({
      today: TODAY,
      clients,
      visits: [
        visit({ client_id: "a", hours: 2, amount: 70, materials_cost: 10 }),
        visit({ client_id: "b", hours: 3, amount: 60 }),
        visit({ client_id: "c", hours: 1, amount: 32 }),
        visit({ client_id: "c", hours: 1, amount: 32, visit_date: "2024-01-01" }),
      ],
    });
    expect(result.target).toBe(31); // middle of 30 and 32; the inactive £20 left out
    expect(result.clients.map((c) => [c.client, c.perHour, c.belowTarget])).toEqual([
      ["Holly Lodge", 20, true],
      ["Mrs Patel", 30, true], // more than 2% under £31
      ["Tom Harris", 32, false],
    ]);
  });

  test("a target the owner gives wins", () => {
    const result = clientReturns({ today: TODAY, clients, visits: [visit({})], target: 40 });
    expect(result.target).toBe(40);
    expect(result.clients[0].belowTarget).toBe(true);
  });
});

describe("price check", () => {
  test("words match whatever their ending", () => {
    expect(keywords("Hedge trimming and edging")).toEqual(["hedg", "trim", "edg"]);
    expect(keywords("hedges trimmed, edges")).toEqual(["hedg", "trimmed", "edg"]);
  });

  test("suggests the usual hours at the target rate plus usual materials, to the nearest £5", () => {
    const visits = [
      visit({
        description: "Garden clearance, 3 bags to tip",
        hours: 6,
        materials_cost: 60,
        amount: 240,
      }),
      visit({
        description: "Clearance of overgrown border",
        hours: 5,
        materials_cost: 70,
        amount: 220,
      }),
      visit({ description: "Full clearance", hours: 7, materials_cost: 65, amount: 280 }),
      visit({ description: "Lawn mowing", hours: 1, amount: 30 }),
    ];
    const check = priceCheck({
      job: "garden clearance",
      visits,
      clients,
      target: 31,
      proposed: 280,
      today: TODAY,
    });
    expect(check.similarVisits).toBe(3);
    expect(check.medianHours).toBe(6);
    expect(check.medianMaterials).toBe(65);
    expect(check.suggested).toBe(250); // 6 x 31 + 65 = 251
    expect(check.difference).toBe(30);
    expect(check.confidence).toBe("fair");
  });

  test("no similar jobs: no suggestion", () => {
    const check = priceCheck({
      job: "pond build",
      visits: [visit({})],
      clients,
      target: 31,
      today: TODAY,
    });
    expect(check.similarVisits).toBe(0);
    expect(check.suggested).toBe(0);
    expect(check.confidence).toBe("none");
  });
});

describe("day plan", () => {
  test("usual length from past visits shows clashes and gaps", () => {
    const visits = [
      visit({ client_id: "a", hours: 3, visit_date: "2026-12-01" }),
      visit({ client_id: "a", hours: 2.5, visit_date: "2026-11-24" }),
      visit({ client_id: "a", hours: 3, visit_date: "2026-11-17" }),
      visit({ client_id: "b", hours: 1, visit_date: "2026-12-01" }),
    ];
    const plan = dayPlan(
      [
        { time: "08:30", client_id: "a", client: "Mrs Patel", booked: 120 },
        { time: "11:00", client_id: "b", client: "Holly Lodge", booked: 60 },
        { time: "14:00", client_id: "c", client: "Tom Harris", booked: 60 },
      ],
      visits,
    );
    expect(plan.jobs.map((j) => [j.client, j.likely, j.over])).toEqual([
      ["Mrs Patel", 180, 60],
      ["Holly Lodge", 60, 0],
      ["Tom Harris", null, null],
    ]);
    expect(plan.clashes).toEqual([
      "Mrs Patel usually takes 180 min and would run 30 min into Holly Lodge at 11:00",
    ]);
    expect(plan.gaps).toEqual(["12:00 to 14:00 (120 min free)"]);
    expect(plan.likelyMinutes).toBe(300);
  });
});

describe("quote chances", () => {
  function quote(over: Partial<QuoteRow>): QuoteRow {
    return {
      id: "q",
      number: "Q-1",
      contact_name: "Customer",
      total: 200,
      status: "accepted",
      issue_date: "2026-09-01",
      sent_at: "2026-09-01T09:00:00Z",
      decided_at: "2026-09-04T09:00:00Z",
      valid_until: null,
      ...over,
    };
  }

  test("too few answered quotes: no percentage, and it says why", () => {
    const result = quoteChances(
      [
        quote({}),
        quote({ status: "declined" }),
        quote({ status: "sent", decided_at: null, sent_at: "2026-12-10T09:00:00Z", number: "Q-9" }),
      ],
      TODAY,
    );
    expect(result.enoughHistory).toBe(false);
    expect(result.open).toHaveLength(1);
    expect(result.open[0].chance).toBeNull();
    expect(result.open[0].reason).toContain("only 2 answered quotes");
  });

  test("a quote gone quiet is less likely than a fresh one", () => {
    const history: QuoteRow[] = [];
    // 6 won within a week, 4 declined, 2 never answered (counted as lost).
    for (let i = 0; i < 6; i++)
      history.push(quote({ number: `W${i}`, decided_at: "2026-09-05T09:00:00Z" }));
    for (let i = 0; i < 4; i++)
      history.push(
        quote({ number: `D${i}`, status: "declined", decided_at: "2026-09-20T09:00:00Z" }),
      );
    for (let i = 0; i < 2; i++)
      history.push(
        quote({
          number: `N${i}`,
          status: "sent",
          decided_at: null,
          sent_at: "2026-08-01T09:00:00Z",
        }),
      );
    const fresh = quote({
      number: "NEW",
      status: "sent",
      decided_at: null,
      sent_at: "2026-12-14T09:00:00Z",
    });
    const quiet = quote({
      number: "OLD",
      status: "sent",
      decided_at: null,
      sent_at: "2026-11-20T09:00:00Z",
    });
    const result = quoteChances([...history, fresh, quiet], TODAY);
    expect(result.decided).toBe(12);
    expect(result.won).toBe(6);
    expect(result.winRate).toBe(50);
    expect(result.usualDaysToYes).toBe(4);
    expect(result.enoughHistory).toBe(true);
    const byNumber = Object.fromEntries(result.open.map((q) => [q.number, q.chance!]));
    expect(byNumber.NEW).toBeGreaterThan(byNumber.OLD);
    expect(byNumber.NEW).toBeLessThanOrEqual(95);
    expect(byNumber.OLD).toBeGreaterThanOrEqual(3);
    // Never answered after NO_ANSWER_DAYS: history, not an open quote.
    expect(result.open.map((q) => q.number).sort()).toEqual(["NEW", "OLD"]);
  });
});

describe("rebooking", () => {
  test("lapsed, occasional, and services not yet had", () => {
    const visits: VisitRow[] = [
      // Mrs Patel: regular until the summer, then nothing: lapsed.
      visit({ client_id: "a", visit_date: "2026-06-01", description: "Lawn mowing", amount: 40 }),
      visit({ client_id: "a", visit_date: "2026-05-01", description: "Lawn mowing", amount: 40 }),
      visit({
        client_id: "a",
        visit_date: "2026-04-01",
        description: "Hedge trimming",
        amount: 90,
      }),
      // Tom Harris: two visits this autumn, nothing booked: occasional.
      visit({
        client_id: "c",
        visit_date: "2026-11-01",
        description: "Leaf clearance",
        amount: 60,
      }),
      visit({ client_id: "c", visit_date: "2026-10-01", description: "Lawn mowing", amount: 32 }),
      // Holly Lodge: would be occasional, but has a booking.
      visit({ client_id: "b", visit_date: "2026-11-20", description: "Lawn mowing", amount: 60 }),
      visit({
        client_id: "b",
        visit_date: "2026-11-10",
        description: "Hedge trimming",
        amount: 60,
      }),
      visit({
        client_id: "b",
        visit_date: "2026-11-01",
        description: "Hedge trimming",
        amount: 60,
      }),
    ];
    const result = rebookingOpportunities({
      today: TODAY,
      clients,
      visits,
      bookedClientIds: new Set(["b"]),
    });
    expect(result.services).toEqual(["lawn", "mowing", "hedge", "trimming"]);
    expect(result.lapsed.map((r) => [r.client, r.monthsSince])).toEqual([["Mrs Patel", 6]]);
    expect(result.occasional).toHaveLength(1);
    expect(result.occasional[0].client).toBe("Tom Harris");
    expect(result.occasional[0].notHad).toEqual(["hedge", "trimming"]);
  });
});

describe("audit fixes", () => {
  test("a garden clearance is priced from garden clearances, broadening only when there are too few", () => {
    const visits = [
      visit({ description: "Garden clearance", hours: 6, materials_cost: 60 }),
      visit({ description: "Garden clearance and tip run", hours: 7, materials_cost: 70 }),
      visit({ description: "Back garden clearance", hours: 5, materials_cost: 65 }),
      visit({ description: "Leaf clearance", hours: 1, materials_cost: 0 }),
      visit({ description: "Leaf clearance", hours: 1, materials_cost: 0 }),
    ];
    const exact = priceCheck({
      job: "garden clearance",
      visits,
      clients,
      target: 30,
      today: TODAY,
    });
    expect(exact.similarVisits).toBe(3);
    expect(exact.broadened).toBe(false);
    const few = priceCheck({
      job: "garden clearance",
      visits: visits.slice(2),
      clients,
      target: 30,
      today: TODAY,
    });
    expect(few.broadened).toBe(true);
    expect(few.matchedOn).toEqual(["clearanc"]);
  });

  test("a quote quieter than any win has ever been is given low odds", () => {
    const q = (over: Partial<QuoteRow>): QuoteRow => ({
      id: "q",
      number: "Q",
      contact_name: "C",
      total: 200,
      status: "accepted",
      issue_date: "2026-09-01",
      sent_at: "2026-09-01T09:00:00Z",
      decided_at: "2026-09-04T09:00:00Z",
      valid_until: null,
      ...over,
    });
    const history: QuoteRow[] = [];
    for (let i = 0; i < 6; i++) history.push(q({ number: `W${i}` }));
    for (let i = 0; i < 4; i++) history.push(q({ number: `D${i}`, status: "declined" }));
    const quiet = q({
      number: "QUIET",
      status: "sent",
      decided_at: null,
      sent_at: "2026-11-20T09:00:00Z",
    });
    const result = quoteChances([...history, quiet], TODAY);
    expect(result.open[0].chance!).toBeLessThan(40);
    expect(result.open[0].reason).toContain(
      "none of your 6 wins with a known date took 25 days or more",
    );
  });
});

describe("second audit", () => {
  test("payments count in the month they arrive", () => {
    const bill = invoice({
      id: "x",
      total: 100,
      status: "paid",
      paid_at: "2026-12-05T10:00:00Z",
      received: 100,
    });
    const receipts = [
      { invoice_id: "x", amount: 30, created_at: "2026-11-20T10:00:00Z" },
      { invoice_id: "x", amount: 70, created_at: "2026-12-05T10:00:00Z" },
    ];
    expect(moneyIn("2026-11", [bill], receipts)).toBe(30);
    expect(moneyIn("2026-12", [bill], receipts)).toBe(70);
    // Part paid, not settled: November still shows the £30.
    const part = { ...bill, status: "sent", paid_at: null, received: 30 };
    expect(moneyIn("2026-11", [part], receipts.slice(0, 1))).toBe(30);
    // Marked paid with no payments recorded: the whole total, in the month marked paid.
    expect(moneyIn("2026-12", [bill], [])).toBe(100);
    // Marked paid by hand after a £30 payment: the rest counts then, never twice.
    expect(moneyIn("2026-12", [bill], receipts.slice(0, 1))).toBe(70);
  });

  test("unknown answer dates are left out of the timing, not guessed as same-day", () => {
    const q = (over: Partial<QuoteRow>): QuoteRow => ({
      id: "q",
      number: "Q",
      contact_name: "C",
      total: 200,
      status: "accepted",
      issue_date: "2026-08-01",
      sent_at: "2026-08-01T09:00:00Z",
      decided_at: null,
      valid_until: null,
      ...over,
    });
    const history = [q({ number: "W1" }), q({ number: "W2" })];
    for (let i = 0; i < 6; i++) history.push(q({ number: `S${i}`, status: "sent" }));
    const fresh = q({ number: "NEW", status: "sent", sent_at: "2026-12-07T09:00:00Z" });
    const result = quoteChances([...history, fresh], TODAY);
    expect(result.decided).toBe(8);
    expect(result.won).toBe(2);
    expect(result.noReply).toBe(6);
    expect(result.declined).toBe(0);
    expect(result.usualDaysToYes).toBeNull();
    const open = result.open[0];
    expect(open.reason).toContain("sent 8 days ago, no reply yet");
    expect(open.reason).toContain("too few answer dates recorded");
    expect(open.reason).not.toContain("wins with a known date");
    expect(open.chance).toBe(25);
  });
});
