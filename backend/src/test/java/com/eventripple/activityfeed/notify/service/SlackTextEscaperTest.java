package com.eventripple.activityfeed.notify.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SlackTextEscaperTest {

    @Test
    void escapesAmpersandAndAngleBrackets() {
        assertThat(SlackTextEscaper.escape("<!channel> & <@U123> > 5"))
                .isEqualTo("&lt;!channel&gt; &amp; &lt;@U123&gt; &gt; 5");
        assertThat(SlackTextEscaper.escape(null)).isEmpty();
    }
}
