package com.example.formats;

import android.content.Context;
import android.os.LocaleList;
import android.text.Annotation;
import android.text.BidiFormatter;
import android.text.SpannableString;
import android.text.TextPaint;
import android.text.method.SingleLineTransformationMethod;
import android.text.style.LocaleSpan;
import android.text.style.ScaleXSpan;
import android.text.style.TtsSpan;
import android.view.textclassifier.TextClassification;
import android.view.textclassifier.TextClassificationContext;
import android.view.textclassifier.TextClassificationManager;
import android.view.textclassifier.TextClassifier;
import android.view.textclassifier.TextLinks;
import android.view.textclassifier.TextSelection;

import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;
import java.util.TreeSet;

/**
 * Small android.text value classes (Annotation, BidiFormatter wrapping, ScaleXSpan,
 * LocaleSpan, TtsSpan builders, SingleLineTransformationMethod) and text classification as a
 * device without a classifier answers it (NO_OP, sessions, TextLinks.apply, entity order).
 */
final class TextBits {
    private TextBits() {}

    private static String hex(CharSequence s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c > 0x7e) {
                sb.append(String.format(Locale.ROOT, "<%04x>", (int) c));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    static String spans() {
        StringBuilder sb = new StringBuilder("textSpans");
        Annotation a = new Annotation("key", "value");
        sb.append(" annotation=").append(a.getKey()).append('=').append(a.getValue())
                .append(',').append(a.getSpanTypeId());
        BidiFormatter ltr = BidiFormatter.getInstance(false);
        sb.append(" bidi=").append(hex(ltr.unicodeWrap("abc"))).append('|')
                .append(hex(ltr.unicodeWrap("אב"))).append('|')
                .append(hex(BidiFormatter.getInstance(true).unicodeWrap("abc"))).append('|')
                .append(ltr.isRtl("אabc")).append(ltr.isRtlContext())
                .append(BidiFormatter.getInstance(new Locale("ar")).isRtlContext())
                .append(BidiFormatter.getInstance().getStereoReset());
        ScaleXSpan scale = new ScaleXSpan(2f);
        TextPaint paint = new TextPaint();
        scale.updateDrawState(paint);
        sb.append(" scaleX=").append(scale.getScaleX()).append(',').append(paint.getTextScaleX());
        LocaleSpan one = new LocaleSpan(Locale.JAPAN);
        LocaleSpan list = new LocaleSpan(LocaleList.forLanguageTags("fr-FR,de"));
        sb.append(" locale=").append(one.getLocale()).append(',')
                .append(list.getLocales().toLanguageTags()).append(',').append(list.getLocale());
        TtsSpan verbatim = new TtsSpan.VerbatimBuilder("abc").build();
        TtsSpan cardinal = new TtsSpan.CardinalBuilder().setNumber(42).build();
        TtsSpan measure = new TtsSpan.MeasureBuilder().setNumber(5).setUnit("meter").build();
        TtsSpan time = new TtsSpan.TimeBuilder().setHours(9).setMinutes(5).build();
        TtsSpan text = new TtsSpan.Builder<>(TtsSpan.TYPE_TEXT)
                .setStringArgument(TtsSpan.ARG_TEXT, "x").build();
        sb.append(" tts=").append(verbatim.getType()).append(':')
                .append(verbatim.getArgs().getString(TtsSpan.ARG_VERBATIM)).append('|')
                .append(cardinal.getType()).append(':')
                .append(cardinal.getArgs().getString(TtsSpan.ARG_NUMBER)).append('|')
                .append(measure.getArgs().getString(TtsSpan.ARG_NUMBER))
                .append(measure.getArgs().getString(TtsSpan.ARG_UNIT)).append('|')
                .append(time.getArgs().getInt(TtsSpan.ARG_HOURS)).append(':')
                .append(time.getArgs().getInt(TtsSpan.ARG_MINUTES)).append('|')
                .append(text.getType()).append(':').append(text.getArgs().getString(TtsSpan.ARG_TEXT));
        CharSequence single = SingleLineTransformationMethod.getInstance()
                .getTransformation("a\nb\rc", null);
        sb.append(" singleLine=").append(hex(single.toString())).append(',')
                .append(single.length());
        return sb.toString();
    }

    static String classifier(Context context) {
        StringBuilder sb = new StringBuilder("textClassifier");
        TextClassificationManager tcm = (TextClassificationManager)
                context.getSystemService(Context.TEXT_CLASSIFICATION_SERVICE);
        TextClassifier tc = tcm.getTextClassifier();
        TextClassification c = tc.classifyText(
                new TextClassification.Request.Builder("call 555", 5, 8).build());
        TextSelection sel = tc.suggestSelection(
                new TextSelection.Request.Builder("call 555", 5, 8).build());
        sb.append(" noOp=").append(tc == TextClassifier.NO_OP).append(',').append(tc)
                .append(" classify=").append(c.getEntityCount()).append(',').append(c.getText())
                .append(',').append(c.getActions().size()).append(" select=")
                .append(sel.getSelectionStartIndex()).append('-').append(sel.getSelectionEndIndex())
                .append(',').append(sel.getTextClassification())
                .append(" links=").append(tc.generateLinks(
                        new TextLinks.Request.Builder("see x.com").build()).getLinks().size());
        TextClassifier session = tcm.createTextClassificationSession(
                new TextClassificationContext.Builder("pkg", TextClassifier.WIDGET_TYPE_TEXTVIEW)
                        .build());
        sb.append(" session=").append(session.isDestroyed());
        session.destroy();
        sb.append(session.isDestroyed());
        try {
            session.classifyText(new TextClassification.Request.Builder("x", 0, 1).build());
            sb.append(",open");
        } catch (IllegalStateException e) {
            sb.append(",IllegalStateException");
        }
        tcm.setTextClassifier(new TextClassifier() {});
        sb.append(" custom=").append(tcm.getTextClassifier() != TextClassifier.NO_OP);
        tcm.setTextClassifier(null);
        TextLinks links = new TextLinks.Builder("go to x.com")
                .addLink(6, 11, Collections.singletonMap(TextClassifier.TYPE_URL, 0.9f)).build();
        SpannableString s = new SpannableString("go to x.com");
        int status = links.apply(s, TextLinks.APPLY_STRATEGY_IGNORE, null);
        int again = links.apply(s, TextLinks.APPLY_STRATEGY_IGNORE, null);
        int other = links.apply(new SpannableString("other"), TextLinks.APPLY_STRATEGY_REPLACE, null);
        TextLinks.TextLinkSpan[] spans = s.getSpans(0, s.length(), TextLinks.TextLinkSpan.class);
        sb.append(" apply=").append(status).append(again).append(other).append(',')
                .append(spans.length).append(',').append(spans[0].getTextLink().getEntity(0))
                .append(s.getSpanStart(spans[0])).append('-').append(s.getSpanEnd(spans[0]));
        TextSelection scored = new TextSelection.Builder(1, 4).setEntityType("phone", 0.5f)
                .setEntityType("address", 0.8f).build();
        sb.append(" entities=").append(scored.getEntity(0)).append(',')
                .append(scored.getConfidenceScore("phone")).append(',')
                .append(scored.getConfidenceScore("none"));
        TextClassifier.EntityConfig config = new TextClassifier.EntityConfig.Builder()
                .setIncludedTypes(Arrays.asList("a")).setExcludedTypes(Arrays.asList("b")).build();
        sb.append(" config=").append(new TreeSet<>(
                config.resolveEntityListModifications(Arrays.asList("b", "c"))));
        try {
            new TextSelection.Request.Builder("abc", 2, 2);
            sb.append(" range=ok");
        } catch (IllegalArgumentException e) {
            sb.append(" range=IllegalArgumentException");
        }
        return sb.toString();
    }
}
