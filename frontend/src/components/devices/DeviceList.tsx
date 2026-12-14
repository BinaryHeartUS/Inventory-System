import { useState, useMemo, type ReactNode } from "react";
import type { AnyDevice } from "../../types/inventory";
import { renderDeviceRow, DEVICE_TABLE_HEADERS } from "../../utils/deviceUtils";
import { DEVICE_SORT_KEYS } from "./deviceFilters";

// ─── Types ────────────────────────────────────────────────────────────────────

type SortKey = (typeof DEVICE_SORT_KEYS)[number];
type SortDir = "asc" | "desc";

export type { SortKey, SortDir };

const HEADER_SORT: Partial<Record<string, SortKey>> = {
  ID: "id",
  Type: "type",
  Brand: "manufacturer",
  Model: "model",
  Year: "year",
  CPU: "cpu",
  OS: "operatingSystem",
  RAM: "ram",
  Storage: "storage",
  Status: "status",
  Chapter: "chapter",
  Acquired: "acquisitionDate",
};

const STATUS_ORDER: Record<string, number> = {
  "Not Started": 0,
  "In Progress": 1,
  "Fully Functional": 2,
  "Ready To Donate": 3,
  Donated: 4,
  Sold: 5,
  Scrapped: 6,
  Unknown: 7,
};

function getValue(d: AnyDevice, key: SortKey): string | number | null {
  return (d as unknown as Record<string, unknown>)[key] as string | number | null;
}

function compare(a: AnyDevice, b: AnyDevice, key: SortKey, dir: SortDir): number {
  const av = getValue(a, key);
  const bv = getValue(b, key);
  let cmp: number;
  if (av == null && bv == null) cmp = 0;
  else if (av == null) cmp = 1;
  else if (bv == null) cmp = -1;
  else if (key === "status")
    cmp = (STATUS_ORDER[av as string] ?? 99) - (STATUS_ORDER[bv as string] ?? 99);
  else if (typeof av === "number" && typeof bv === "number") cmp = av - bv;
  else cmp = String(av).localeCompare(String(bv));
  return dir === "asc" ? cmp : -cmp;
}

// ─── Sort icon ────────────────────────────────────────────────────────────────

function SortIcon({
  col,
  sortKey,
  sortDir,
}: {
  col: string;
  sortKey: SortKey | null;
  sortDir: SortDir;
}) {
  const key = HEADER_SORT[col];
  if (!key) return null;
  const active = sortKey === key;
  return (
    <span
      className={`ml-1 inline-flex flex-col leading-none ${active ? "text-heart-blue" : "text-slate-300"}`}
    >
      <svg
        width="8"
        height="5"
        viewBox="0 0 8 5"
        fill="currentColor"
        className={active && sortDir === "asc" ? "text-heart-blue" : "text-slate-300"}
      >
        <path d="M4 0L8 5H0L4 0Z" />
      </svg>
      <svg
        width="8"
        height="5"
        viewBox="0 0 8 5"
        fill="currentColor"
        className="mt-0.5"
        style={{ opacity: active && sortDir === "desc" ? 1 : 0.3 }}
      >
        <path d="M4 5L0 0H8L4 5Z" />
      </svg>
    </span>
  );
}

// ─── DeviceList ───────────────────────────────────────────────────────────────

/**
 * Renders a sortable table of devices.
 *
 * - `exclude`: column header names to hide (e.g. `['CPU', 'RAM', 'Storage', 'Details']`)
 * - `onSelect`: if provided, clicking a row calls this instead of navigating to the detail page
 * - `emptyMessage`: content shown when `devices` is empty
 * - `sortKey`/`sortDir`/`onSort`: when `onSort` is provided the component is *controlled* — it
 *   renders `devices` in the given order (assumed already sorted server-side) and reports header
 *   clicks via `onSort` instead of sorting locally.
 */
export function DeviceList({
  devices,
  exclude = [],
  onSelect,
  emptyMessage = "No devices found.",
  sortKey: sortKeyProp,
  sortDir: sortDirProp,
  onSort,
  bounded = false,
  scrollFooter,
}: {
  devices: AnyDevice[];
  exclude?: string[];
  onSelect: (id: number) => void;
  emptyMessage?: React.ReactNode;
  sortKey?: SortKey;
  sortDir?: SortDir;
  onSort?: (key: SortKey, dir: SortDir) => void;
  bounded?: boolean;
  scrollFooter?: ReactNode;
}) {
  const controlled = onSort !== undefined;
  const [internalSortKey, setInternalSortKey] = useState<SortKey | null>("id");
  const [internalSortDir, setInternalSortDir] = useState<SortDir>("asc");
  const sortKey = controlled ? (sortKeyProp ?? null) : internalSortKey;
  const sortDir = controlled ? (sortDirProp ?? "asc") : internalSortDir;

  const visibleHeaders = DEVICE_TABLE_HEADERS.filter((h) => !exclude.includes(h));

  function handleHeaderClick(col: string) {
    const key = HEADER_SORT[col];
    if (!key) return;
    const nextDir: SortDir = sortKey === key && sortDir === "asc" ? "desc" : "asc";
    if (controlled) {
      onSort!(key, nextDir);
    } else if (sortKey === key) {
      setInternalSortDir((d) => (d === "asc" ? "desc" : "asc"));
    } else {
      setInternalSortKey(key);
      setInternalSortDir("asc");
    }
  }

  const sorted = useMemo(() => {
    if (controlled || !sortKey) return devices;
    return [...devices].sort((a, b) => compare(a, b, sortKey, sortDir));
  }, [devices, sortKey, sortDir, controlled]);

  return (
    <div
      className={bounded ? "device-list-scroll overflow-auto sm:max-h-[60vh]" : "overflow-x-auto"}
      role={bounded ? "region" : undefined}
      aria-label={bounded ? "Device list" : undefined}
      tabIndex={bounded ? 0 : undefined}
    >
      <table className="w-full text-sm responsive-cards">
        <thead className={bounded ? "sm:sticky sm:top-0 sm:z-10" : undefined}>
          <tr className="bg-slate-50 border-b border-slate-100">
            {visibleHeaders.map((h) => {
              const sortable = !!HEADER_SORT[h];
              return (
                <th
                  key={h}
                  onClick={() => handleHeaderClick(h)}
                  className={`px-5 py-4 text-left text-xs font-semibold uppercase tracking-wider whitespace-nowrap select-none ${
                    sortable
                      ? "text-slate-500 hover:text-slate-800 cursor-pointer"
                      : "text-slate-400"
                  } ${sortKey === HEADER_SORT[h] ? "text-heart-blue" : ""}`}
                >
                  <span className="inline-flex items-center">
                    {h}
                    <SortIcon col={h} sortKey={sortKey} sortDir={sortDir} />
                  </span>
                </th>
              );
            })}
          </tr>
        </thead>
        <tbody className="divide-y divide-slate-100">
          {sorted.length === 0 ? (
            <tr>
              <td
                colSpan={visibleHeaders.length}
                className="px-5 py-12 text-center text-sm text-slate-400"
              >
                {emptyMessage}
              </td>
            </tr>
          ) : (
            sorted.map((d) => renderDeviceRow(d, exclude, onSelect))
          )}
        </tbody>
      </table>
      {scrollFooter && <div className="sticky left-0">{scrollFooter}</div>}
    </div>
  );
}
