package android.view;

import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import droiduin.Internal;

/**
 * The hidden pre-API-29 render node that older androidx and Compose ({@code RenderNodeApi23},
 * {@code GraphicsLayerV23}) link against; not public API. Delegates to
 * {@link android.graphics.RenderNode}. As in AOSP before API 29, the camera distance is the
 * raw (negative) camera location and the layer type stands for the compositing layer.
 */
@Internal
public final class RenderNode {
    final android.graphics.RenderNode mNode;
    private Paint mLayerPaint;

    private RenderNode(String name) {
        mNode = new android.graphics.RenderNode(name, DisplayListCanvas::new);
    }

    public static RenderNode create(String name, View owningView) {
        return new RenderNode(name);
    }

    public DisplayListCanvas start(int width, int height) {
        return (DisplayListCanvas) mNode.startRecording(width, height);
    }

    public void end(DisplayListCanvas canvas) {
        mNode.endRecording();
    }

    public boolean isValid() {
        return mNode.hasDisplayList();
    }

    public void discardDisplayList() {
        mNode.discardDisplayList();
    }

    public boolean setLeftTopRightBottom(int left, int top, int right, int bottom) {
        return mNode.setPosition(left, top, right, bottom);
    }

    public boolean offsetLeftAndRight(int offset) {
        return mNode.offsetLeftAndRight(offset);
    }

    public boolean offsetTopAndBottom(int offset) {
        return mNode.offsetTopAndBottom(offset);
    }

    public boolean setAlpha(float alpha) {
        return mNode.setAlpha(alpha);
    }

    public float getAlpha() {
        return mNode.getAlpha();
    }

    public boolean setHasOverlappingRendering(boolean hasOverlappingRendering) {
        return mNode.setHasOverlappingRendering(hasOverlappingRendering);
    }

    public boolean hasOverlappingRendering() {
        return mNode.hasOverlappingRendering();
    }

    public boolean setElevation(float elevation) {
        return mNode.setElevation(elevation);
    }

    public float getElevation() {
        return mNode.getElevation();
    }

    public boolean setTranslationX(float translationX) {
        return mNode.setTranslationX(translationX);
    }

    public float getTranslationX() {
        return mNode.getTranslationX();
    }

    public boolean setTranslationY(float translationY) {
        return mNode.setTranslationY(translationY);
    }

    public float getTranslationY() {
        return mNode.getTranslationY();
    }

    public boolean setTranslationZ(float translationZ) {
        return mNode.setTranslationZ(translationZ);
    }

    public float getTranslationZ() {
        return mNode.getTranslationZ();
    }

    public boolean setScaleX(float scaleX) {
        return mNode.setScaleX(scaleX);
    }

    public float getScaleX() {
        return mNode.getScaleX();
    }

    public boolean setScaleY(float scaleY) {
        return mNode.setScaleY(scaleY);
    }

    public float getScaleY() {
        return mNode.getScaleY();
    }

    public boolean setRotation(float rotation) {
        return mNode.setRotationZ(rotation);
    }

    public float getRotation() {
        return mNode.getRotationZ();
    }

    public boolean setRotationX(float rotationX) {
        return mNode.setRotationX(rotationX);
    }

    public float getRotationX() {
        return mNode.getRotationX();
    }

    public boolean setRotationY(float rotationY) {
        return mNode.setRotationY(rotationY);
    }

    public float getRotationY() {
        return mNode.getRotationY();
    }

    public boolean setPivotX(float pivotX) {
        return mNode.setPivotX(pivotX);
    }

    public float getPivotX() {
        return mNode.getPivotX();
    }

    public boolean setPivotY(float pivotY) {
        return mNode.setPivotY(pivotY);
    }

    public float getPivotY() {
        return mNode.getPivotY();
    }

    /** The camera location: negative, in inches (AOSP before API 29). */
    public boolean setCameraDistance(float distance) {
        return mNode.setCameraDistance(Math.abs(distance));
    }

    public float getCameraDistance() {
        return -mNode.getCameraDistance();
    }

    public boolean setClipToBounds(boolean clipToBounds) {
        return mNode.setClipToBounds(clipToBounds);
    }

    public boolean setClipToOutline(boolean clipToOutline) {
        return mNode.setClipToOutline(clipToOutline);
    }

    public boolean getClipToOutline() {
        return mNode.getClipToOutline();
    }

    public boolean setOutline(Outline outline) {
        return mNode.setOutline(outline);
    }

    public boolean setAmbientShadowColor(int color) {
        return mNode.setAmbientShadowColor(color);
    }

    public int getAmbientShadowColor() {
        return mNode.getAmbientShadowColor();
    }

    public boolean setSpotShadowColor(int color) {
        return mNode.setSpotShadowColor(color);
    }

    public int getSpotShadowColor() {
        return mNode.getSpotShadowColor();
    }

    /** {@link View#LAYER_TYPE_NONE} or a compositing layer. */
    public boolean setLayerType(int layerType) {
        return mNode.setUseCompositingLayer(layerType != View.LAYER_TYPE_NONE, mLayerPaint);
    }

    public boolean setLayerPaint(Paint paint) {
        mLayerPaint = paint;
        return mNode.setUseCompositingLayer(mNode.getUseCompositingLayer(), paint);
    }

    public boolean hasIdentityMatrix() {
        return mNode.hasIdentityMatrix();
    }

    public void getMatrix(Matrix outMatrix) {
        mNode.getMatrix(outMatrix);
    }

    public void getInverseMatrix(Matrix outMatrix) {
        mNode.getInverseMatrix(outMatrix);
    }
}
