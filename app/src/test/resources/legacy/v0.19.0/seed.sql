INSERT INTO subscriptions (uid, service_id, url, name, avatar_url, subscriber_count, description)
VALUES (12, 0, 'https://example.invalid/channel/intermediate', 'Intermediate channel', NULL, 64, 'Synthetic subscription');

INSERT INTO streams (uid, service_id, url, title, stream_type, duration, uploader, thumbnail_url)
VALUES (21, 0, 'https://example.invalid/middle/a', 'Intermediate A', 'VIDEO_STREAM', 130, 'Synthetic creator', 'https://example.invalid/thumb/a'),
       (22, 2, 'https://example.invalid/middle/b', 'Intermediate retired B', 'AUDIO_STREAM', 131, 'Synthetic creator', NULL);

INSERT INTO playlists (uid, name, thumbnail_url)
VALUES (31, 'Intermediate playlist', 'https://example.invalid/thumb/a');

INSERT INTO playlist_stream_join (playlist_id, stream_id, join_index)
VALUES (31, 21, 0), (31, 22, 1), (31, 21, 2);

INSERT INTO stream_history (stream_id, access_date, repeat_count) VALUES (21, 1580515201000, 2);
INSERT INTO stream_state (stream_id, progress_time) VALUES (21, 17125);
INSERT INTO feed (stream_id, subscription_id) VALUES (21, 12);
INSERT INTO feed_group (uid, name, icon_id, sort_order) VALUES (41, 'Intermediate group', 1, 0);
INSERT INTO feed_group_subscription_join (group_id, subscription_id) VALUES (41, 12);
INSERT INTO feed_last_updated (subscription_id, last_updated) VALUES (12, 1580515202000);

INSERT INTO remote_playlists (uid, service_id, name, url, thumbnail_url, uploader, stream_count)
VALUES (51, 2, 'Intermediate bookmark', 'https://example.invalid/middle/bookmark', NULL, 'Synthetic creator', 3);

INSERT INTO search_history (id, creation_date, service_id, search)
VALUES (61, 1580515203000, 0, ' intermediate search '),
       (62, 1580515204000, 0, 'intermediate search');
