DROP PROCEDURE IF EXISTS Insert_Note;

CREATE OR REPLACE PROCEDURE Insert_Note(
    IN p_Text VARCHAR(500),
    IN p_Date TIMESTAMPTZ,
    IN p_Asset_ID INTEGER,
    IN p_Author_ID INTEGER,
    IN p_Author_Name VARCHAR(50),
    OUT p_Note_ID INTEGER
)
LANGUAGE plpgsql
AS $$
BEGIN
    INSERT INTO Note (Text, Date, Asset_ID, Author_ID, Author_Name)
    VALUES (p_Text, p_Date, p_Asset_ID, p_Author_ID, p_Author_Name)
    RETURNING ID INTO p_Note_ID;
END;
$$;
