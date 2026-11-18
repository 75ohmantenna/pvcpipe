INSERT INTO subscriptions (uid, service_id, url, name, avatar_url, subscriber_count, description, notification_mode)
VALUES (11, 0, 'https://video.example.invalid/channel/fixture', 'Fixture channel', 'https://video.example.invalid/avatar.png', 12, 'Synthetic subscription', 0);

INSERT INTO feed_group (uid, name, icon_id, sort_order)
VALUES (21, 'Fixture group', 0, 0);
INSERT INTO feed_group_subscription_join (group_id, subscription_id) VALUES (21, 11);

INSERT INTO remote_playlists (uid, service_id, name, url, thumbnail_url, uploader, display_index, stream_count)
VALUES (31, 0, 'Fixture bookmark', 'https://video.example.invalid/playlist/remote-fixture', 'https://video.example.invalid/bookmark.png', 'Fixture channel', 1, 2);

INSERT INTO streams (uid, service_id, url, title, stream_type, duration, uploader, uploader_url, thumbnail_url)
VALUES (101, 0, 'https://video.example.invalid/watch/a', 'Fixture stream A', 'VIDEO_STREAM', 180, 'Fixture channel', 'https://video.example.invalid/channel/fixture', 'https://video.example.invalid/a.png');

INSERT INTO streams (uid, service_id, url, title, stream_type, duration, uploader, uploader_url, thumbnail_url)
VALUES (102, 3, 'https://retired.example.invalid/watch/b', 'Fixture stream B', 'VIDEO_STREAM', 240, 'Fixture retired channel', 'https://retired.example.invalid/channel/fixture', 'https://retired.example.invalid/b.png');

INSERT INTO playlists (uid, name, is_thumbnail_permanent, thumbnail_stream_id, display_index)
VALUES (41, 'Fixture playlist', 0, 101, 0);
INSERT INTO playlist_stream_join (playlist_id, stream_id, join_index) VALUES (41, 101, 0), (41, 102, 1), (41, 101, 2);

INSERT INTO feed (stream_id, subscription_id) VALUES (101, 11);
INSERT INTO stream_history (stream_id, access_date, repeat_count) VALUES (101, 1700000000000, 3);
INSERT INTO stream_state (stream_id, progress_time) VALUES (101, 42000);
