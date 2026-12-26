package com.studiocam.pro.camera

object GlShaders {

    const val VERTEX_SHADER = """
        attribute vec4 aPosition;
        attribute vec4 aTexCoord;
        uniform mat4 uTexMatrix;
        varying vec2 vTexCoord;
        varying vec2 vScreenUv;
        void main() {
            gl_Position = aPosition;
            vScreenUv = aTexCoord.xy;
            vTexCoord = (uTexMatrix * aTexCoord).xy;
        }
    """

    const val FRAGMENT_SHADER = """
        #extension GL_OES_EGL_image_external : require
        precision mediump float;

        uniform samplerExternalOES sCamera;
        uniform sampler2D sMask;
        uniform sampler2D sCaption;

        uniform int uFilterId;
        uniform float uSmooth;
        uniform float uBrighten;
        uniform float uWarmth;
        uniform float uBokehStrength;
        uniform int uUseBokeh;
        uniform int uUseCaption;
        uniform int uLetterbox;
        uniform vec2 uTexelSize;

        varying vec2 vTexCoord;
        varying vec2 vScreenUv;

        // Detect natural human skin tones in YCbCr color space
        float skinMask(vec3 rgb) {
            float y  =  0.299 * rgb.r + 0.587 * rgb.g + 0.114 * rgb.b;
            float cb = -0.169 * rgb.r - 0.331 * rgb.g + 0.500 * rgb.b + 0.5;
            float cr =  0.500 * rgb.r - 0.419 * rgb.g - 0.081 * rgb.b + 0.5;
            float cbMatch = smoothstep(0.28, 0.34, cb) * (1.0 - smoothstep(0.49, 0.56, cb));
            float crMatch = smoothstep(0.51, 0.56, cr) * (1.0 - smoothstep(0.68, 0.75, cr));
            float yMatch  = smoothstep(0.10, 0.22, y);
            return cbMatch * crMatch * yMatch;
        }

        // Edge-preserving bilateral blur applied selectively to skin tones
        vec3 applyBeauty(vec3 base, vec2 uv) {
            if (uSmooth <= 0.01 && uBrighten <= 0.01 && uWarmth <= 0.01) return base;
            float isSkin = skinMask(base);
            vec3 outCol = base;

            if (uSmooth > 0.01 && isSkin > 0.05) {
                vec3 sum = base;
                float total = 1.0;
                vec2 step = uTexelSize * (2.2 + uSmooth * 2.5);
                for (int x = -2; x <= 2; x++) {
                    for (int y = -2; y <= 2; y++) {
                        if (x == 0 && y == 0) continue;
                        vec3 s = texture2D(sCamera, uv + vec2(float(x), float(y)) * step).rgb;
                        float diff = length(s - base);
                        float w = exp(-(diff * diff) / 0.022) * exp(-float(x*x + y*y) / 8.0);
                        sum += s * w;
                        total += w;
                    }
                }
                vec3 smoothed = sum / total;
                outCol = mix(base, smoothed, isSkin * uSmooth * 0.82);
            }

            // Subtle natural face brightening + rosy warmth
            outCol += vec3(uBrighten * 0.09) * (0.4 + 0.6 * isSkin);
            outCol.r += uWarmth * 0.05 * isSkin;
            outCol.g += uWarmth * 0.015 * isSkin;
            outCol.b -= uWarmth * 0.025 * isSkin;
            return clamp(outCol, 0.0, 1.0);
        }

        // Smooth circular bokeh blur for Portrait mode background
        vec3 applyBokeh(vec3 fg, vec2 uv, float maskVal) {
            float blurAmount = (1.0 - smoothstep(0.28, 0.78, maskVal)) * uBokehStrength;
            if (blurAmount <= 0.02) return fg;
            vec3 acc = fg;
            float wSum = 1.0;
            vec2 radius = uTexelSize * (7.0 * blurAmount);
            // 12-tap ring disk approximation
            for (int i = 0; i < 12; i++) {
                float angle = float(i) * 0.5235988; // 30 deg
                vec2 off = vec2(cos(angle), sin(angle));
                vec3 s1 = texture2D(sCamera, uv + off * radius * 0.55).rgb;
                vec3 s2 = texture2D(sCamera, uv + off * radius).rgb;
                acc += s1 * 0.85 + s2 * 0.65;
                wSum += 1.5;
            }
            return acc / wSum;
        }

        float luma(vec3 c) {
            return dot(c, vec3(0.2126, 0.7152, 0.0722));
        }

        vec3 applyFilter(vec3 c, int id) {
            if (id == 0) {
                return c; // Original
            } else if (id == 1) {
                // Pure Studio: clean daylight balance, gentle shadow lift & crisp contrast
                c = pow(c, vec3(0.96));
                c = (c - 0.5) * 1.07 + 0.5;
                c = mix(vec3(luma(c)), c, 1.06);
                return clamp(c, 0.0, 1.0);
            } else if (id == 2) {
                // Hollywood Teal & Orange
                float l = luma(c);
                vec3 shadows = vec3(0.02, 0.14, 0.22);
                vec3 highs   = vec3(0.22, 0.11, 0.01);
                vec3 graded  = mix(c + shadows * (1.0 - l), c + highs * l, 0.68);
                graded = (graded - 0.5) * 1.14 + 0.5;
                return clamp(graded, 0.0, 1.0);
            } else if (id == 3) {
                // Kodak Gold: warm vintage film highlights
                c.r = pow(c.r, 0.92) * 1.04;
                c.g = pow(c.g, 0.97) * 1.01;
                c.b = pow(c.b, 1.08) * 0.92;
                c = c * 0.96 + vec3(0.025, 0.018, 0.005);
                return clamp(c, 0.0, 1.0);
            } else if (id == 4) {
                // Fuji Classic: balanced cool greens & velvety blacks
                float l = luma(c);
                c = mix(vec3(l), c, 1.08);
                c.g = clamp(c.g * 1.03, 0.0, 1.0);
                c.b = clamp(c.b * 1.02 + 0.01, 0.0, 1.0);
                c = (c - 0.5) * 1.10 + 0.51;
                return clamp(c, 0.0, 1.0);
            } else if (id == 5) {
                // Moody Cinema: muted saturation, deep shadows
                float l = luma(c);
                c = mix(vec3(l), c, 0.80);
                c = pow(c, vec3(1.06));
                c = (c - 0.5) * 1.16 + 0.49;
                c.b += 0.02 * (1.0 - l);
                return clamp(c, 0.0, 1.0);
            } else if (id == 6) {
                // Noir B&W: high-contrast monochrome film
                float l = luma(c);
                l = (l - 0.5) * 1.32 + 0.5;
                l = clamp(l, 0.0, 1.0);
                return vec3(l);
            } else {
                // Warm Natural (Quran / Portrait Studio)
                c.r = clamp(c.r * 1.04 + 0.012, 0.0, 1.0);
                c.g = clamp(c.g * 1.01 + 0.004, 0.0, 1.0);
                c.b = clamp(c.b * 0.94, 0.0, 1.0);
                c = pow(c, vec3(0.97));
                return clamp(c, 0.0, 1.0);
            }
        }

        void main() {
            vec3 cam = texture2D(sCamera, vTexCoord).rgb;
            vec3 beauty = applyBeauty(cam, vTexCoord);

            vec3 composed = beauty;
            if (uUseBokeh == 1) {
                float m = texture2D(sMask, vec2(vScreenUv.x, 1.0 - vScreenUv.y)).r;
                composed = applyBokeh(beauty, vTexCoord, m);
            }

            vec3 graded = applyFilter(composed, uFilterId);

            // Subtle vignette for Cinema & Moody looks
            if (uFilterId == 2 || uFilterId == 5 || uFilterId == 6) {
                vec2 center = vScreenUv - 0.5;
                float vig = 1.0 - dot(center, center) * 0.55;
                graded *= clamp(vig, 0.65, 1.0);
            }

            // Optional Cinema 2.39:1 letterbox bars
            if (uLetterbox == 1) {
                if (vScreenUv.y < 0.12 || vScreenUv.y > 0.88) {
                    graded = vec3(0.0);
                }
            }

            // Burned-in live Arabic captions overlay
            if (uUseCaption == 1) {
                vec2 capUv = vec2(vScreenUv.x, 1.0 - vScreenUv.y);
                vec4 cap = texture2D(sCaption, capUv);
                graded = mix(graded, cap.rgb, cap.a);
            }

            gl_FragColor = vec4(graded, 1.0);
        }
    """
}
