import { beforeEach, describe, expect, it, vi } from "vitest";
import type { CsvCell } from "../utils/csv";

const csv = vi.hoisted(() => ({
  downloadCsv: vi.fn<(filename: string, header: string[], rows: CsvCell[][]) => void>(),
}));

vi.mock("../utils/csv", () => ({
  downloadCsv: csv.downloadCsv,
  today: () => "2026-11-30",
}));

import { device } from "../stories/fixtures";
import { exportInInventoryDevices } from "./reportExport";

describe("report exports", () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it("includes Fully Functional devices in the pipeline CSV", () => {
    exportInInventoryDevices(
      [
        { ...device, status: "Fully Functional" },
        { ...device, id: 43, status: "Donated" },
      ],
      "central"
    );

    expect(csv.downloadCsv).toHaveBeenCalledOnce();
    const call = csv.downloadCsv.mock.calls[0];
    if (!call) throw new Error("Expected a pipeline CSV download");
    const [, headers, rows] = call;
    expect(headers).toContain("Status");
    expect(rows.map((row) => row[10])).toEqual(["Fully Functional"]);
  });
});
