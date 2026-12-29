-- Keep existing vectors and document versions when enriching the exact-match index.
UPDATE knowledge_chunk c
SET identifiers = ARRAY(
    SELECT DISTINCT name FROM (
        SELECT unnest(c.identifiers) AS name
        UNION ALL
        SELECT split_part(path, '.', -1) FROM unnest(c.identifiers) AS path
        WHERE path LIKE '%.%' AND split_part(path, '.', -1) ~ '^[a-z][a-z0-9_]*$'
    ) names ORDER BY name
)
WHERE EXISTS (SELECT 1 FROM unnest(c.identifiers) AS path WHERE path LIKE '%.%');
