import { expect, test } from "bun:test";
import { monthlySummary, monthName, morningBriefing } from "./team-words.ts";

const quiet = {
  enquiries: [],
  todayJobs: 0,
  firstJobAt: null,
  weather: null,
  rainMoves: null,
  overdue: null,
  unbilled: null,
  quietQuotes: 0,
  emailsToAnswer: 0,
};

test("a busy morning, most useful first", () => {
  expect(
    morningBriefing({
      enquiries: [
        { name: "Sarah Jones", area: "HP9", fits: "Thursday (about 6 min from Mrs Patel)" },
        { name: "Dave", area: null, fits: null },
      ],
      todayJobs: 4,
      firstJobAt: "08:30",
      weather: "70% chance of rain",
      rainMoves: "2 lawn jobs could move to Friday, which looks dry.",
      overdue: { total: "£420.00", count: 2 },
      unbilled: { total: "£310.00", count: 3 },
      quietQuotes: 1,
      emailsToAnswer: 1,
    }),
  ).toBe(
    "Morning. 2 new enquiries: Sarah Jones (HP9), would fit Thursday (about 6 min from Mrs Patel); Dave. " +
      "1 email waiting for a reply. Today: 4 jobs, first at 08:30. 70% chance of rain. " +
      "2 lawn jobs could move to Friday, which looks dry. £420.00 overdue on 2 invoices. " +
      "£310.00 of finished work still to invoice. 1 quote has gone quiet; Rowan has nudges ready.",
  );
});

test("a quiet morning says so", () => {
  expect(morningBriefing(quiet)).toBe("Morning. Nothing booked today.");
});

test("the month's summary", () => {
  expect(
    monthlySummary({
      month: "November 2026",
      workDone: "£3,200.00",
      paidIn: "£2,900.00",
      materials: "£240.00",
      runningCosts: "£410.00",
      profit: "£2,550.00 profit",
      hours: 96,
      workChange: -12,
      outstanding: "£1,840.00",
      unbilled: "£310.00",
      belowTarget: ["Holly Lodge (£20.00/h)"],
    }),
  ).toBe(
    "November 2026: £3,200.00 of work done over 96 hours, 12% down on the month before. " +
      "£2,900.00 came in. Materials £240.00, running costs £410.00, leaving £2,550.00 profit. " +
      "Still owed: £1,840.00; still to invoice: £310.00. Earning below your usual rate: Holly Lodge (£20.00/h).",
  );
  expect(monthName("2026-11")).toBe("November 2026");
  expect(monthName("2027-01")).toBe("January 2027");
});
