// Where jobs are, and roughly how long it takes to drive between them.
//
// UK postcodes are turned into points with postcodes.io (free, no key). Real
// driving times need a paid routing service, so distances here are straight
// lines with a road factor, and minutes assume an average speed on the lanes
// and A-roads of a rural round. Good enough to group jobs and compare orders;
// every figure that comes from here is called an estimate.

export type Point = { lat: number; lng: number };

/** Straight-line distance between points on the earth, in km. */
export function kmBetween(a: Point, b: Point): number {
  const rad = Math.PI / 180;
  const dLat = (b.lat - a.lat) * rad;
  const dLng = (b.lng - a.lng) * rad;
  const h =
    Math.sin(dLat / 2) ** 2 +
    Math.cos(a.lat * rad) * Math.cos(b.lat * rad) * Math.sin(dLng / 2) ** 2;
  return 2 * 6371 * Math.asin(Math.min(1, Math.sqrt(h)));
}

/** Roads wind: a straight line is about three quarters of the way by road. */
export const ROAD_FACTOR = 1.35;
/** Average speed, km/h, on a round of villages and A-roads. */
export const AVERAGE_KMH = 40;

export function driveMinutes(a: Point, b: Point): number {
  return Math.round(((kmBetween(a, b) * ROAD_FACTOR) / AVERAGE_KMH) * 60);
}

const POSTCODE = /\b([A-Z]{1,2}\d[A-Z\d]?)\s*(\d[A-Z]{2})\b/i;

/** The full postcode in an address, tidied ("hp225ab" -> "HP22 5AB"), or null. */
export function postcodeIn(address: string | null | undefined): string | null {
  const m = address?.match(POSTCODE);
  return m ? `${m[1].toUpperCase()} ${m[2].toUpperCase()}` : null;
}

/** The district ("HP22"): what the owner would call the area. */
export function districtOf(postcode: string): string {
  return postcode.split(" ")[0];
}

/** Total estimated minutes driving between stops in the order given. */
export function routeMinutes(stops: Point[]): number {
  let total = 0;
  for (let i = 1; i < stops.length; i++) total += driveMinutes(stops[i - 1], stops[i]);
  return total;
}

/**
 * A shorter order for the stops: start at the first, go to the nearest stop
 * not yet visited, and so on, then improve by reversing stretches (2-opt)
 * while that shortens it. Returns indexes into [stops]. The first stop stays
 * first, since that is usually the job with a fixed start time.
 */
export function shorterOrder(stops: Point[]): number[] {
  if (stops.length <= 2) return stops.map((_, i) => i);
  const left = new Set(stops.map((_, i) => i).slice(1));
  const order = [0];
  while (left.size) {
    const last = stops[order[order.length - 1]];
    let best = -1;
    let bestKm = Infinity;
    for (const i of left) {
      const km = kmBetween(last, stops[i]);
      if (km < bestKm) {
        bestKm = km;
        best = i;
      }
    }
    order.push(best);
    left.delete(best);
  }
  const length = (o: number[]) => {
    let km = 0;
    for (let i = 1; i < o.length; i++) km += kmBetween(stops[o[i - 1]], stops[o[i]]);
    return km;
  };
  let improved = true;
  while (improved) {
    improved = false;
    for (let i = 1; i < order.length - 1; i++) {
      for (let j = i + 1; j < order.length; j++) {
        const next = [
          ...order.slice(0, i),
          ...order.slice(i, j + 1).reverse(),
          ...order.slice(j + 1),
        ];
        if (length(next) + 1e-9 < length(order)) {
          order.splice(0, order.length, ...next);
          improved = true;
        }
      }
    }
  }
  return order;
}

/** Look up many postcodes at once (postcodes.io takes 100 a request). */
export async function locate(
  postcodes: string[],
  fetcher: typeof fetch = fetch,
): Promise<Map<string, Point>> {
  const found = new Map<string, Point>();
  const unique = [...new Set(postcodes)];
  for (let i = 0; i < unique.length; i += 100) {
    const batch = unique.slice(i, i + 100);
    try {
      const response = await fetcher("https://api.postcodes.io/postcodes", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ postcodes: batch }),
        signal: AbortSignal.timeout(8_000),
      });
      if (!response.ok) continue;
      const data = (await response.json()) as {
        result?: { query: string; result: { latitude: number; longitude: number } | null }[];
      };
      for (const row of data.result ?? []) {
        if (row.result) {
          found.set(row.query.toUpperCase(), {
            lat: row.result.latitude,
            lng: row.result.longitude,
          });
        }
      }
    } catch (error) {
      console.error("Postcode lookup failed:", (error as Error).message);
    }
  }
  return found;
}

// ---------------------------------------------------------------------------
// Weather
// ---------------------------------------------------------------------------

export type DayWeather = { date: string; rainChance: number; rainMm: number; high: number | null };

/** A day too wet for rain-sensitive work. */
export function isWet(day: DayWeather): boolean {
  return day.rainChance >= 60 || day.rainMm >= 3;
}

const RAIN_SENSITIVE =
  /\b(mow|mowing|lawn|grass|strim|scarif|aerat|turf|seed|edging|edge|fence paint|stain|treat|weedkill|spray|feed)\w*/i;

/** Work that rain spoils or stops: mowing, lawn care, painting and treating. */
export function rainSensitive(description: string | null | undefined): boolean {
  return !!description && RAIN_SENSITIVE.test(description);
}

/** Seven days' rain from Open-Meteo (free, no key) for a point. */
export async function forecast(at: Point, fetcher: typeof fetch = fetch): Promise<DayWeather[]> {
  try {
    const response = await fetcher(
      "https://api.open-meteo.com/v1/forecast" +
        `?latitude=${at.lat.toFixed(3)}&longitude=${at.lng.toFixed(3)}` +
        "&daily=precipitation_probability_max,precipitation_sum,temperature_2m_max" +
        "&timezone=Europe%2FLondon&forecast_days=7",
      { signal: AbortSignal.timeout(8_000) },
    );
    if (!response.ok) return [];
    const data = (await response.json()) as {
      daily?: {
        time: string[];
        precipitation_probability_max: (number | null)[];
        precipitation_sum: (number | null)[];
        temperature_2m_max: (number | null)[];
      };
    };
    const d = data.daily;
    if (!d) return [];
    return d.time.map((date, i) => ({
      date,
      rainChance: d.precipitation_probability_max[i] ?? 0,
      rainMm: d.precipitation_sum[i] ?? 0,
      high: d.temperature_2m_max[i] == null ? null : Math.round(d.temperature_2m_max[i]!),
    }));
  } catch (error) {
    console.error("Forecast failed:", (error as Error).message);
    return [];
  }
}

/** The middle of the points: where the round's weather is fetched for. */
export function centreOf(points: Point[]): Point | null {
  if (!points.length) return null;
  return {
    lat: points.reduce((s, p) => s + p.lat, 0) / points.length,
    lng: points.reduce((s, p) => s + p.lng, 0) / points.length,
  };
}
