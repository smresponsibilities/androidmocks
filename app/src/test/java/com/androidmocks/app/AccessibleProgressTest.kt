package com.androidmocks.app

import org.junit.Test

class AccessibleProgressTest {
    @Test fun nonFiniteDisabledAndBoundedProgress() {
        for (range in listOf(-180.0..180.0, -89.0..89.0, 0.0..359.0, 25.0..200.0)) {
            for (value in listOf(Float.NaN,Float.POSITIVE_INFINITY,Float.NEGATIVE_INFINITY)) {
                check(accessibleProgress(true,value,range)==null)
                check(accessibleProgress(false,value,range)==null)
            }
            for(value in listOf(-Float.MAX_VALUE,-360f,-90f,-0f,1f,30f,89f,180f,359f,Float.MAX_VALUE)) {
                check(accessibleProgress(false,value,range)==null)
                check(accessibleProgress(true,value,range)==value.toDouble().coerceIn(range))
            }
        }
    }
}
