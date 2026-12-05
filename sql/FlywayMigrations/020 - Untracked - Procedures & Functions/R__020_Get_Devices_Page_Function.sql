DROP FUNCTION IF EXISTS Get_Devices_Page;

-- Paginated / filtered / sorted device listing.
-- All list-page filtering and sorting lives here (never built as SQL strings in Java).
-- p_chapter_ids: NULL = all chapters (national); otherwise restricts to the given chapter IDs.
-- p_limit: NULL = no limit (used for export / "fetch all matching" callers).
CREATE OR REPLACE FUNCTION Get_Devices_Page(
    p_chapter_ids INTEGER[] DEFAULT NULL,
    p_search TEXT DEFAULT NULL,
    p_types TEXT[] DEFAULT NULL,
    p_statuses STATUS[] DEFAULT NULL,
    p_operating_systems TEXT[] DEFAULT NULL,
    p_include_unspecified_operating_system BOOLEAN DEFAULT FALSE,
    p_stuck_only BOOLEAN DEFAULT FALSE,
    p_donor_id INTEGER DEFAULT NULL,
    p_recipient_id INTEGER DEFAULT NULL,
    p_sort TEXT DEFAULT 'id',
    p_dir TEXT DEFAULT 'asc',
    p_year_from INTEGER DEFAULT NULL,
    p_year_to INTEGER DEFAULT NULL,
    p_limit INTEGER DEFAULT NULL,
    p_offset INTEGER DEFAULT 0,
    p_acquired_from DATE DEFAULT NULL,
    p_acquired_to DATE DEFAULT NULL
)
RETURNS TABLE (
    type VARCHAR(10),
    ID INTEGER,
    acquisition_date DATE,
    value NUMERIC,
    manufacturer VARCHAR(50),
    model VARCHAR(50),
    serial_number VARCHAR(100),
    year INTEGER,
    CPU VARCHAR(50),
    RAM INTEGER,
    RAM_generation VARCHAR(20),
    storage_amount INTEGER,
    storage_type VARCHAR(30),
    status STATUS,
    has_wifi BOOLEAN,
    includes_charger CHARGER_STATUS,
    design_capacity INTEGER,
    actual_capacity INTEGER,
    battery_health NUMERIC,
    working_battery WORKING_BATTERY,
    chapter Name_Type,
    donated_date DATE,
    operating_system VARCHAR(50),
    donor_id INTEGER,
    recipient_id INTEGER,
    device_stuck BOOLEAN,
    chapter_id INTEGER
)
LANGUAGE plpgsql
AS $$
BEGIN
    RETURN QUERY
    SELECT gd.*
    FROM Get_Devices gd
    -- Compute a single text sort key once (via LATERAL). Numeric columns are zero-padded and
    -- dates ISO-formatted so one text key orders every column type correctly; direction is
    -- then applied with just two ORDER BY expressions below.
    CROSS JOIN LATERAL (
      SELECT 
        CASE p_sort
          WHEN 'type' THEN lower(gd.type)
          WHEN 'manufacturer' THEN lower(gd.manufacturer)
          WHEN 'model' THEN lower(gd.model)
          WHEN 'cpu' THEN lower(gd.CPU)
          WHEN 'operatingSystem' THEN lower(gd.operating_system)
          WHEN 'chapter' THEN lower(gd.chapter::text)
          WHEN 'status' THEN CASE gd.status
              WHEN 'Not Started' THEN '0' WHEN 'In Progress' THEN '1'
              WHEN 'Fully Functional' THEN '2' WHEN 'Ready To Donate' THEN '3'
              WHEN 'Donated' THEN '4' WHEN 'Sold' THEN '5'
              WHEN 'Scrapped' THEN '6' ELSE '7' END
          WHEN 'year' THEN lpad(gd.year::text, 12, '0')
          WHEN 'ram' THEN lpad(gd.RAM::text, 12, '0')
          WHEN 'storage' THEN lpad(gd.storage_amount::text, 12, '0')
          WHEN 'acquisitionDate' THEN to_char(gd.acquisition_date, 'YYYY-MM-DD')
          ELSE lpad(gd.ID::text, 12, '0')
        END 
        AS sort_key
    ) AS k
    WHERE (p_chapter_ids IS NULL OR gd.chapter_id = ANY(p_chapter_ids))
      AND (p_types IS NULL OR gd.type = ANY(p_types))
      AND (p_statuses IS NULL OR gd.status = ANY(p_statuses))
      AND (
        (p_operating_systems IS NULL AND NOT p_include_unspecified_operating_system)
        OR gd.operating_system = ANY(p_operating_systems)
        OR (p_include_unspecified_operating_system AND gd.operating_system IS NULL)
      )
      AND (NOT p_stuck_only OR gd.device_stuck)
      AND (p_donor_id IS NULL OR gd.donor_id = p_donor_id)
      AND (p_recipient_id IS NULL OR gd.recipient_id = p_recipient_id)
      AND (p_year_from IS NULL OR gd.year >= p_year_from)
      AND (p_year_to IS NULL OR gd.year <= p_year_to)
      AND (p_acquired_from IS NULL OR gd.acquisition_date >= p_acquired_from)
      AND (p_acquired_to IS NULL OR gd.acquisition_date <= p_acquired_to)
      AND (p_search IS NULL OR p_search = '' OR gd::text ILIKE '%' || p_search || '%')
    ORDER BY
      CASE WHEN p_dir <> 'desc' THEN k.sort_key END ASC NULLS LAST,
      CASE WHEN p_dir = 'desc' THEN k.sort_key END DESC NULLS LAST,
      gd.ID
    LIMIT p_limit OFFSET COALESCE(p_offset, 0);
END;
$$;
