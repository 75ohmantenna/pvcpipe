INSERT INTO subscriptions (uid, service_id, url, name, avatar_url, subscriber_count, description)
VALUES (11, 0, 'https://example.invalid/channel/early', 'Early channel', NULL, 42, 'Synthetic subscription');

INSERT INTO watch_history (title, url, stream_id, thumbnail_url, uploader, duration, creation_date, service_id, id)
VALUES ('Older title', 'https://example.invalid/early/a', 'early-a', NULL, 'Early creator', 120, 1514764801000, 0, 21),
       ('Newer title', 'https://example.invalid/early/a', 'early-a', NULL, 'Early creator', 125, 1514764802000, 0, 22);

INSERT INTO search_history (search, creation_date, service_id, id)
VALUES (' older search ', 1514764803000, 0, 31),
       ('older search', 1514764804000, 0, 32);
