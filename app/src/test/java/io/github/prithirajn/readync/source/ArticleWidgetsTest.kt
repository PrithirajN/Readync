package io.github.prithirajn.readync.source

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleWidgetsTest {
    // Collider's quiz (Dec 2026): a CSS quiz in a widget card in the article body.
    @Test fun quizLeavesTheArticle() {
        val page = """<section id="article-body" class="article-body"><div class="content-block-regular">
<p>Jessica Biel and Daniel Craig star in the drama, out next spring on the streamer.</p>
<div class="dynamic-widget-placement"><div class="w-display-card-vignette"><div class="cq-quiz"><div class="cq-ambience"></div>
<input class="cq-step" type="radio" name="s"><div class="cq-slides"><div class="cq-intro-hero"><span class="cq-eyebrow">Collider Exclusive · 8 Questions</span>
<p>Four great love stories, and four completely different ideas of what love actually is.</p><div><div><p>QUESTION 1 / 8 THE MEETING</p></div></div></div></div></div></div></div>
<p>The trailer shows the couple's first meeting in a small seaside town.</p></div></section>"""
        val out = SffArticleReader.withoutWidgets(page)
        assertFalse(out.contains("Four great love stories"))
        assertFalse(out.contains("QUESTION 1"))
        assertTrue(out.contains("Jessica Biel"))
        assertTrue(out.contains("first meeting in a small seaside town"))
        val rich = SffArticleReader.sanitizeRichArticleHtml(out, "https://collider.com/x/")
        assertTrue(rich.contains("seaside town") && !rich.contains("love stories"))
    }

    @Test fun ordinaryClassesStay() {
        val page = """<div class="article-content"><p>Pollinators and quizzical looks are fine here, really.</p></div><div class="pollen-count"><p>Still here.</p></div>"""
        assertTrue(SffArticleReader.withoutWidgets(page).contains("Still here."))
        assertTrue(SffArticleReader.withoutWidgets(page).contains("Pollinators"))
    }

    // Collider's "Add Collider on Google" buttons (Valnet sites).
    @Test fun followOnGoogleButtonsGo() {
        val page = """<div class="content"><p>The film follows a couple through one last summer together before the end.</p>
<div class="w-google-addus-btn--article-header-variants is-mobile-only"><div class="w-google-addus-btn w-google-addus-btn--article-full"><div class="btn-fab google">Add <b>Collider</b> on Google
<span class="w-google-addus-btn__article-actions"><a href="https://google.com/x">Add as Preferred Source</a><a href="https://google.com/y">Follow on Google Discover</a></span></div></div></div>
<p>Its new trailer arrived this week with a release date for next spring.</p></div>"""
        val rich = SffArticleReader.sanitizeRichArticleHtml(SffArticleReader.withoutWidgets(page), "https://collider.com/x/")
        assertFalse(rich.contains("Preferred Source") || rich.contains("Discover"))
        assertTrue(rich.contains("one last summer") && rich.contains("release date"))
    }

    // Collider's article body is a <section>; the sign-in box beside it in <article> stays out.
    @Test fun articleBodyInASectionAndNoSignIn() {
        val page = """<article class="w-article"><a class="w-header-user-box on-load-show" id="login-button-article-sidebar"><div class="user-box-title">Sign in to your Collider account</div></a>
<section id="article-body" class="article-body valnet-segment-Movies"><div class="content-block-regular"><p>Joshua and his husband try to carry on with life as it was, even though one of them is already dead.</p>
<div><p>The new trailer gives a first look at the couple's final days together by the sea.</p></div></div></section></article>"""
        val body = SffArticleReader.contentDiv(SffArticleReader.withoutWidgets(page))!!
        assertTrue(body.contains("already dead") && body.contains("final days together"))
        assertFalse(body.contains("Sign in"))
        assertFalse(SffArticleReader.withoutWidgets(page).contains("Sign in to your"))
    }
}
