package us.shandian.giga.postprocessing;

import org.schabi.newpipe.streams.WebMReader.TrackKind;
import org.schabi.newpipe.streams.WebMReader.WebMTrack;
import org.schabi.newpipe.streams.WebMWriter;
import org.schabi.newpipe.streams.io.SharpStream;

import java.io.IOException;

/*
 * @author kapodamy
 */
class WebMMuxer extends Postprocessing {
    private static final long serialVersionUID = 1L;

    WebMMuxer() {
        super(true, true, ALGORITHM_WEBM_MUXER);
    }

    @Override
    int process(final SharpStream out, final SharpStream... sources) throws IOException {
        final WebMWriter muxer = new WebMWriter(sources);
        muxer.parseSources();

        // youtube uses a webm with a fake video track that acts as a "cover image"
        final int[] indexes = new int[sources.length];

        for (int i = 0; i < sources.length; i++) {
            final WebMTrack[] tracks = muxer.getTracksFromSource(i);
            for (int j = 0; j < tracks.length; j++) {
                if (tracks[j].kind == TrackKind.Audio) {
                    indexes[i] = j;
                    i = sources.length;
                    break;
                }
            }
        }

        muxer.selectTracks(indexes);
        muxer.build(out);

        return OK_RESULT;
    }

}
