package jp.essential.app.feature.weather

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.Color

/**
 * Android 13+ (API 33+) 向け フォトリアル 3D ボリューメトリック大気・天体・雲 AGSL シェーダー。
 * - 物理散乱風の大気グラデーション＋朝夕ビーナスベルト
 * - 太陽 Limb Darkening（周辺減光）・多重コロナ・薄明光線・色収差付き上品なレンズフレア
 * - 銀河中心コア（琥珀〜淡藍）＆暗黒ダストレーン付き天の川星雲
 * - 4/3オクターブ最適化 FBM 2層立体雲（太陽光3段階自己遮蔽＋逆光シルバーライニング）
 * - 雲内シートライトニング・有機的 3D 濃霧・にわか雨の切れ間光
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal object WeatherSkyShader {

    private const val AGSL_SOURCE = """
        uniform float2 uResolution;
        uniform float uTime;
        uniform float3 uSkyTop;
        uniform float3 uSkyMid;
        uniform float3 uSkyBottom;
        uniform float3 uHorizonGlow;
        uniform float3 uCloudLit;
        uniform float3 uCloudShadow;
        uniform float uCloudCoverage;
        uniform float uCloudDensity;
        uniform float uCloudHeightBias;
        uniform float uCloudEntranceOffset;
        uniform float uSunIntensity;
        uniform float uSunHaloReveal;
        uniform float2 uSunPos;
        uniform float3 uSunColor;
        uniform float uRayStrength;
        uniform float uFlareStrength;
        uniform float uTwilightStrength;
        uniform float uCirrusStrength;
        uniform float uFogStrength;
        uniform float uMilkyWayStrength;
        uniform float uMoonIntensity;
        uniform float2 uMoonPos;
        uniform float uLightningIntensity;
        uniform float2 uLightningPos;

        // 最後の 1/255 バンディング防止ディザー専用（大きな座標でも FP16 オーバーフローしない低倍率計算）。
        float ditherHash(float2 frag) {
            float2 q = mod(frag, 16.0);
            float h = sin(q.x * 1.137 + q.y * 2.713) * 11.41;
            return fract(h) - 0.5;
        }

        // 格子 (floor) も大きな乗算ハッシュも使わない、Adreno 等のモバイル GPU (FP16) で絶対に割れない
        // 非対称 3 波合成の滑らか波動ノイズ（値域 -1.0..1.0、X字パターンを抑止）。
        float organicWave(float2 p) {
            float a = sin(p.x * 1.13 + sin(p.y * 0.87 + 0.6) * 0.95);
            float b = cos(p.y * 1.29 - cos(p.x * 0.93 - 1.1) * 0.90);
            float c = sin((p.x * 0.72 + p.y * 0.69) + cos(p.x * 0.58 - p.y * 0.61) * 0.85);
            return (a + b + c) * 0.3333;
        }

        // 近景主役雲・天の川用 5 オクターブ渦ドメインワープ FBM（三角形割れゼロ・モクモク立体雲）
        float fbm4(float2 p) {
            float v = 0.0;
            float a = 0.50;
            float norm = 0.0;
            mat2 rot = mat2(0.76, 0.65, -0.65, 0.76);
            for (int i = 0; i < 5; i++) {
                float g = organicWave(p);
                v += a * (g * 0.5 + 0.5);
                norm += a;
                p = rot * p * 1.94 + float2(g * 1.15 + 1.9, -g * 0.92 + 2.7);
                a *= 0.52;
            }
            return v / max(norm, 0.0001);
        }

        // 遠景雲・ドメインワープ・ダストレーン用 3 オクターブ FBM（低負荷・FP16 完全安全）
        float fbm3(float2 p) {
            float v = 0.0;
            float a = 0.54;
            float norm = 0.0;
            mat2 rot = mat2(0.78, -0.62, 0.62, 0.78);
            for (int i = 0; i < 3; i++) {
                float g = organicWave(p);
                v += a * (g * 0.5 + 0.5);
                norm += a;
                p = rot * p * 1.90 + float2(g * 0.95 - 1.4, g * 0.82 + 2.1);
                a *= 0.50;
            }
            return v / max(norm, 0.0001);
        }

        float cloudNear(float2 uv, float depthScale, float speed, float timeOffset, float coverage) {
            float2 p = float2((uv.x - 0.5) * depthScale * 1.9, (uv.y + uCloudHeightBias) * depthScale * 1.7);
            p.x += uTime * speed + timeOffset + uCloudEntranceOffset * 1.35;
            float w1 = fbm3(p * 0.58 + float2(uTime * speed * 0.16, 1.4)) - 0.5;
            float w2 = fbm3(p * 0.58 + float2(-2.3, uTime * speed * 0.12 + 0.8)) - 0.5;
            float2 warped = p + float2(w1 * 1.55, w2 * 1.25);
            float base = fbm4(warped);
            // 積雲・層積雲のふっくらした丸い雲塊（billow）と繊細な縁のほつれを合成
            float billow = 1.0 - abs(organicWave(warped * 1.32 + float2(0.8, -0.5)));
            float wispy = fbm3(warped * 2.35 + float2(uTime * speed * 0.24, -1.2));
            float sculpted = base * 0.72 + billow * 0.17 + wispy * 0.11;
            return smoothstep(coverage, coverage + 0.39, sculpted);
        }

        float cloudFar(float2 uv, float depthScale, float speed, float timeOffset, float coverage) {
            float2 p = float2((uv.x - 0.5) * depthScale * 1.8, (uv.y + uCloudHeightBias) * depthScale * 1.6);
            p.x += uTime * speed + timeOffset + uCloudEntranceOffset * 0.90;
            float w = fbm3(p * 0.55 + float2(-0.8, 1.3)) - 0.5;
            float base = fbm3(p + float2(w * 1.1 + 0.5, -w * 0.85 - 0.3));
            return smoothstep(coverage, coverage + 0.38, base);
        }

        half4 main(float2 fragCoord) {
            float2 res = max(uResolution, float2(1.0));
            float2 uv = fragCoord / res;
            float aspect = res.x / res.y;
            float2 p = float2((uv.x - 0.5) * aspect, uv.y);

            // 1) 物理散乱風の大気グラデーション + 朝夕ビーナスベルト
            float tMid = smoothstep(0.0, 0.56, uv.y);
            float tBot = smoothstep(0.36, 1.0, uv.y);
            float3 sky = mix(uSkyTop, uSkyMid, tMid);
            sky = mix(sky, uSkyBottom, tBot);

            float hDot = (uv.y - 0.46) / 0.24;
            sky += uHorizonGlow * exp(-(hDot * hDot)) * 0.42;

            if (uTwilightStrength > 0.001) {
                // 朝焼け・夕焼け特有のピンク〜紫藍の帯（Belt of Venus）
                float bDot = (uv.y - 0.30) / 0.14;
                sky += float3(0.55, 0.26, 0.46) * exp(-(bDot * bDot)) * uTwilightStrength * 0.26;
                float gDot = (uv.y - 0.50) / 0.16;
                sky += float3(0.95, 0.48, 0.22) * exp(-(gDot * gDot)) * uTwilightStrength * 0.24;
            }

            // 2) 天文写真風 天の川星雲（銀河中心の暖色コア＋青白い外腕＋暗黒ダストレーン）
            if (uMilkyWayStrength > 0.001) {
                float2 mc = uv - float2(0.48, 0.25);
                float ca = cos(0.44);
                float sa = sin(0.44);
                float2 mr = float2(mc.x * ca - mc.y * sa, mc.x * sa + mc.y * ca);
                float my = mr.y / 0.145;
                float bandEnv = exp(-(my * my)) * smoothstep(0.82, 0.06, abs(mr.x));
                float neb = fbm4(mr * float2(5.2, 9.8) + float2(1.9, 1.1));
                float dust = smoothstep(0.40, 0.72, fbm3(mr * float2(7.8, 14.2) + float2(2.8, 1.6)));
                float mw = bandEnv * smoothstep(0.26, 0.82, neb) * (1.0 - dust * 0.60);
                // 銀河中心（やや右寄りの暖かな琥珀コア）
                float cDist = length((mr - float2(0.08, 0.01)) * float2(2.6, 5.2));
                float coreWarm = exp(-(cDist * cDist));
                sky += float3(0.42, 0.58, 0.98) * mw * uMilkyWayStrength * 0.34;
                sky += float3(0.92, 0.72, 0.58) * mw * coreWarm * uMilkyWayStrength * 0.24;
                sky += float3(0.78, 0.86, 1.0) * bandEnv * pow(max(neb, 0.0001), 2.4) * uMilkyWayStrength * 0.18;
            }

            // 3) 太陽（光学 Mie 前方散乱＋加算のみ白熱芯 — 目玉焼き輪っか・朝夕白飛びを完全解消）
            float2 sunP = float2((uSunPos.x - 0.5) * aspect, uSunPos.y);
            float2 toSun = p - sunP;
            float sunDist = length(toSun);
            if (uSunIntensity > 0.001) {
                float twDim = mix(1.0, 0.64, uTwilightStrength);
                float glare = (0.011 / (sunDist * sunDist * 28.0 + 0.026)) * 0.34 * twDim;
                float wideHalo = exp(-sunDist * 2.6) * 0.14 * twDim;
                float midCorona = exp(-sunDist * 9.0) * 0.22 * twDim;
                float tightCorona = exp(-sunDist * 22.0) * 0.36;
                sky += uSunColor * (wideHalo + midCorona) * uSunIntensity;
                sky += mix(uSunColor, float3(1.0, 0.99, 0.95), 0.68) * (tightCorona + glare) * uSunIntensity;

                // 朝夕は太陽真下の地平線帯へ控えめな温色を足し、空全体と一体化する。
                if (uTwilightStrength > 0.001) {
                    float dxH = (uv.x - uSunPos.x) / 0.38;
                    float dyH = (uv.y - max(uSunPos.y + 0.08, 0.46)) / 0.18;
                    sky += uSunColor * exp(-(dxH * dxH + dyH * dyH)) * uTwilightStrength * 0.18;
                }

                // 加算ベースの純白〜淡金の太陽芯（オレンジの輪っかが出ないようにする）
                float coreR = 0.026;
                float coreSoft = exp(-(sunDist * sunDist) / (coreR * coreR * 0.80));
                float coreCrisp = smoothstep(coreR * 1.55, coreR * 0.12, sunDist);
                sky += float3(1.0, 0.985, 0.94) * (coreCrisp * 0.42 + coreSoft * 0.50) * uSunIntensity;

                // 巻層雲越しに見える、ごく淡い 22° 暈（かさ）。起動モーションでは中心から滑らかに広がる。
                if (uCirrusStrength > 0.001) {
                    float haloRadius = mix(0.18, 0.25, uSunHaloReveal);
                    float ringD = (sunDist - haloRadius) / 0.055;
                    sky += float3(0.60, 0.66, 0.95) * exp(-(ringD * ringD)) * 0.065 * uSunIntensity * uSunHaloReveal * uCirrusStrength;
                }

                if (uRayStrength > 0.001) {
                    float ang = atan(toSun.y + 0.0001, toSun.x + 0.0001);
                    float beamNoise = 0.5 + 0.5 * sin(ang * 7.0 + uTime * 0.28 + fbm3(float2(ang * 2.0, uTime * 0.14)) * 1.6);
                    float radialFade = smoothstep(0.038, 0.20, sunDist) * smoothstep(0.92, 0.16, sunDist);
                    float lowerMask = smoothstep(-0.08, 0.88, sin(ang)) * radialFade;
                    float rays = pow(max(beamNoise, 0.0001), 4.6) * lowerMask * exp(-sunDist * 1.8);
                    sky += uSunColor * rays * uRayStrength * 0.14;
                }

                // 控えめで上品な色収差レンズフレア（太陽と画面中心を結ぶ軸上）
                if (uFlareStrength > 0.001) {
                    float2 axis = float2(0.0, 0.46) - sunP;
                    float2 f1 = sunP + axis * 0.58;
                    float2 f2 = sunP + axis * 1.08;
                    float2 f3 = sunP + axis * 1.48;
                    float d1 = length(p - f1);
                    float d2 = length(p - f2);
                    float d3 = length(p - f3);
                    float nd1 = d1 / 0.044;
                    float g1 = exp(-(nd1 * nd1)) * 0.055;
                    float ringDist = (d2 - 0.046) / 0.015;
                    float g2 = exp(-(ringDist * ringDist)) * 0.026;
                    float nd3 = d3 / 0.024;
                    float g3 = exp(-(nd3 * nd3)) * 0.044;
                    sky += float3(1.0, 0.88, 0.68) * g1 * uFlareStrength;
                    sky += float3(0.62, 0.88, 1.0) * g2 * uFlareStrength;
                    sky += float3(0.86, 0.72, 1.0) * g3 * uFlareStrength;
                }
            }

            // 3.5) 月光の大気散乱（夜空・天の川そのものを月光で照らし、月が空気の奥に溶け込むようにする）
            // 中心の強い点光源（mTight）を抑えることで、三日月・半月の暗部や移動時の二重残像感を防ぐ。
            float2 moonP = float2((uMoonPos.x - 0.5) * aspect, uMoonPos.y);
            float moonDist = length(p - moonP);
            if (uMoonIntensity > 0.001) {
                float mWide = exp(-moonDist * 3.0) * 0.14;
                float mMid = exp(-moonDist * 7.5) * 0.15;
                float mTight = exp(-moonDist * 18.0) * 0.07;
                float mRim = exp(-(moonDist - 0.092) * (moonDist - 0.092) / 0.0032) * 0.045;
                float wispNoise = fbm3(p * 3.8 + float2(uTime * 0.08, 1.9));
                float haloOrganic = 0.78 + 0.34 * wispNoise;
                float3 moonLightColor = float3(0.72, 0.83, 1.0);
                sky += moonLightColor * (mWide + mMid * haloOrganic + mRim * haloOrganic) * uMoonIntensity;
                sky += float3(0.86, 0.92, 1.0) * mTight * uMoonIntensity;
            }

            // 4) 2層 3D ボリューメトリック雲（3段階自己遮蔽＋逆光シルバーライニング＋朝夕下面照光＋雲内稲妻）
            if (uCloudDensity > 0.001) {
                float perspFactor = 0.78 + uv.y * 0.42;
                float2 perspUv = float2(0.5 + (uv.x - 0.5) * perspFactor, uv.y * 1.16);
                float topFade = 1.0 - smoothstep(0.32, 0.78, uv.y);
                float lowerWispFade = smoothstep(0.96, 0.22, uv.y);
                float layerFade = mix(topFade, lowerWispFade, 0.22);

                float2 lightDir = normalize(sunP - p + float2(0.0001, -0.0001)) * 0.040;

                // 遠景層（3オクターブで軽量）
                float covFar = mix(0.76, 0.22, uCloudCoverage);
                float dFar = cloudFar(perspUv, 2.65, 0.15, 3.7, covFar);
                float farVertical = smoothstep(0.46, 0.02, uv.y);
                float3 farColor = mix(uCloudShadow, uCloudLit, 0.36 + farVertical * 0.38);
                sky = mix(sky, farColor, clamp(dFar * layerFade * uCloudDensity * 0.56, 0.0, 0.90));

                // 近景・主役層（5オクターブ＋2段階自己遮蔽＋パウダー散乱＋雲底の重厚な陰影）
                float covNear = mix(0.72, 0.16, uCloudCoverage);
                float dNear = cloudNear(perspUv, 1.85, 0.28, 11.4, covNear);
                float dNearClose = cloudFar(perspUv + lightDir * 0.88, 1.85, 0.28, 11.4, covNear);
                float dNearFar = cloudFar(perspUv + lightDir * 2.10, 1.85, 0.28, 11.4, covNear);

                float litDiff = (dNear - (dNearClose * 0.58 + dNearFar * 0.42)) * 2.15;
                // 雲の薄い縁に光が柔らかく透ける Beer-Lambert 風パウダー効果
                float powder = (1.0 - exp(-dNear * 2.8)) * exp(-dNearFar * 1.35) * 0.34;
                float cloudBellyShadow = smoothstep(0.14, 0.56, uv.y) * smoothstep(0.28, 0.86, dNear) * 0.28;
                float selfShadow = clamp(0.22 + litDiff + powder + smoothstep(0.36, -0.02, uv.y) * 0.34 - cloudBellyShadow, 0.05, 0.98);
                float rimLight = exp(-sunDist * 4.2) * (1.0 - dNear * 0.68) * smoothstep(0.06, 0.68, dNear) * uSunIntensity;
                float moonRimLight = exp(-moonDist * 4.5) * (1.0 - dNear * 0.66) * smoothstep(0.06, 0.68, dNear) * uMoonIntensity;
                float3 nearColor = mix(uCloudShadow, uCloudLit, selfShadow);
                nearColor += uSunColor * rimLight * 0.48;
                nearColor += float3(0.76, 0.86, 1.0) * moonRimLight * 0.36;

                // 朝夕のマジックアワー下面＆斜面照光（雲の縁が桃〜ラベンダー〜茜に染まる）
                if (uTwilightStrength > 0.001) {
                    float underLit = smoothstep(0.08, 0.44, uv.y) * (1.0 - selfShadow * 0.65) * dNear;
                    float crestPink = smoothstep(0.42, 0.92, selfShadow) * dNear;
                    nearColor += float3(1.0, 0.56, 0.38) * underLit * uTwilightStrength * 0.26;
                    nearColor += float3(0.95, 0.68, 0.78) * crestPink * uTwilightStrength * 0.22;
                }

                // 落雷時の雲内部散乱（暗黒積乱雲の凹凸と縁が青白く透過発光）
                if (uLightningIntensity > 0.001) {
                    float2 lPos = float2((uLightningPos.x - 0.5) * aspect, uLightningPos.y);
                    float lDist = length(p - lPos);
                    float cloudPocket = smoothstep(0.24, 0.85, dNear) * exp(-lDist * 3.8);
                    float edgeScatter = exp(-lDist * 4.8) * (1.0 - dNear * 0.45) * 0.35;
                    nearColor += float3(0.62, 0.80, 1.0) * (cloudPocket * 0.72 + edgeScatter * 0.55) * uLightningIntensity;
                    sky += float3(0.38, 0.56, 0.92) * exp(-lDist * 3.2) * uLightningIntensity * 0.22;
                }

                sky = mix(sky, nearColor, clamp(dNear * layerFade * uCloudDensity * 0.92, 0.0, 0.96));
            }

            // 4.5) 巻雲（すじ雲）: 上空に斜めに流れる繊細な筋状の薄雲（起動時は横方向へ滑らかに滑り込む）
            if (uCirrusStrength > 0.001) {
                float2 cp = float2((uv.x - 0.5) * aspect * 0.95 + uv.y * 0.62, uv.y * 4.6 - (uv.x - 0.5) * 1.05);
                float driftX = uCloudEntranceOffset * 0.85;
                float streakA = fbm3(float2(cp.x * 0.85 + uTime * 0.012 + driftX, cp.y * 3.6 + 1.3));
                float streakB = fbm3(float2(cp.x * 1.55 - uTime * 0.008 + driftX * 1.15 + 3.1, cp.y * 5.4 + 0.4));
                float streak = smoothstep(0.53, 0.74, streakA * 0.62 + streakB * 0.46);
                float cirrusMask = smoothstep(0.66, 0.08, uv.y) * (0.55 + 0.45 * exp(-sunDist * 1.6));
                float3 cirrusColor = mix(float3(0.80, 0.85, 0.97), float3(1.0, 0.98, 0.95), exp(-sunDist * 2.6));
                sky = mix(sky, cirrusColor, clamp(streak * cirrusMask * 0.34 * uCirrusStrength, 0.0, 0.5));
            }

            // 5) 3D ボリューメトリック渦霧・雲海
            if (uFogStrength > 0.001) {
                float2 fUv1 = float2(uv.x * 3.8 + uTime * 0.20, uv.y * 5.2);
                float2 fUv2 = float2(uv.x * 5.4 - uTime * 0.13 + 2.3, uv.y * 6.8 + 1.4);
                float f1 = fbm3(fUv1);
                float f2 = fbm3(fUv2);
                float fogMask = smoothstep(0.06, 0.94, uv.y) * smoothstep(0.28, 0.80, f1 * 0.58 + f2 * 0.46);
                float lowMist = smoothstep(0.34, 1.0, uv.y) * (0.35 + 0.65 * f2);
                float3 fogColor = mix(uSkyBottom, uCloudLit, 0.58);
                sky = mix(sky, fogColor, clamp((fogMask * 0.62 + lowMist * 0.34) * uFogStrength, 0.0, 0.78));
            }

            // 6) ごく繊細なシネマティック・ビネット & FP16 安全ディザー
            float vig = smoothstep(0.95, 0.22, length((uv - 0.5) * float2(1.05, 0.88)));
            sky *= mix(0.84, 1.0, vig);
            sky += ditherHash(fragCoord) * (1.0 / 255.0);

            return half4(clamp(sky, 0.0, 1.0), 1.0);
        }
    """

    fun createOrNull(): RuntimeShader? = runCatching { RuntimeShader(AGSL_SOURCE) }.getOrNull()

    fun updateUniforms(
        shader: RuntimeShader,
        width: Float,
        height: Float,
        timeSeconds: Float,
        condition: WeatherCondition,
        timeOfDay: SkyTimeOfDay,
        palette: WeatherSkyPalette,
        lightningIntensity: Float,
        lightningX: Float,
        lightningY: Float,
        dayProgress: Float? = null,
        nightProgress: Float? = null,
        moonIntensity: Float = 0f,
        sunReveal: Float = 1f,
        sunHaloReveal: Float = 1f,
        sunOffsetX: Float = 0f,
        sunOffsetY: Float = 0f,
        moonOffsetX: Float = 0f,
        moonOffsetY: Float = 0f,
        cloudReveal: Float = 1f,
        cloudEntranceOffset: Float = 0f,
        milkyWayReveal: Float = 1f,
    ) {
        val cloudCoverage = when (condition) {
            WeatherCondition.Clear -> when (timeOfDay) {
                SkyTimeOfDay.Night -> 0.0f
                else -> 0.05f // 快晴: 澄み渡った青空を主役に、ごく薄い高層雲のみ
            }
            WeatherCondition.PartlyCloudy -> 0.56f // 晴れ時々曇り: 白く立体的なモクモク積雲がしっかり半分覆う
            WeatherCondition.Cloudy -> 0.84f       // 曇り: 空全体を覆う分厚い多層曇り雲
            WeatherCondition.Fog -> 0.58f          // 霧: 雲より濃厚な水平ミストが主役
            WeatherCondition.Drizzle -> 0.78f
            WeatherCondition.Rain -> 0.88f
            WeatherCondition.Showers -> 0.68f      // にわか雨: ちぎれ雲の間から陽光と雨が共存
            WeatherCondition.Thunderstorm -> 0.96f
            WeatherCondition.Snow -> 0.74f
        }
        val cloudDensity = when (condition) {
            WeatherCondition.Clear -> when (timeOfDay) {
                SkyTimeOfDay.Night -> 0.0f
                else -> 0.08f
            }
            WeatherCondition.PartlyCloudy -> 0.90f
            WeatherCondition.Cloudy -> 0.98f
            WeatherCondition.Fog -> 0.65f
            WeatherCondition.Drizzle -> 0.88f
            WeatherCondition.Rain -> 0.98f
            WeatherCondition.Showers -> 0.90f
            WeatherCondition.Thunderstorm -> 1.00f
            WeatherCondition.Snow -> 0.86f
        }
        val sunIntensity = when (condition) {
            WeatherCondition.Clear -> when (timeOfDay) {
                SkyTimeOfDay.Day -> 1.00f
                SkyTimeOfDay.Dawn, SkyTimeOfDay.Dusk -> 0.96f
                SkyTimeOfDay.Night -> 0.0f
            }
            WeatherCondition.PartlyCloudy -> when (timeOfDay) {
                SkyTimeOfDay.Day -> 0.72f
                SkyTimeOfDay.Dawn, SkyTimeOfDay.Dusk -> 0.66f
                SkyTimeOfDay.Night -> 0.0f
            }
            WeatherCondition.Showers -> if (timeOfDay != SkyTimeOfDay.Night) 0.58f else 0.0f
            WeatherCondition.Fog -> if (timeOfDay != SkyTimeOfDay.Night) 0.34f else 0.0f
            WeatherCondition.Cloudy -> when (timeOfDay) {
                SkyTimeOfDay.Dawn, SkyTimeOfDay.Dusk -> 0.22f
                SkyTimeOfDay.Day -> 0.14f
                SkyTimeOfDay.Night -> 0.0f
            }
            else -> 0.0f
        }
        val (sunX, sunY) = if (dayProgress != null) {
            computeSunOrbitPosition(dayProgress)
        } else {
            when (timeOfDay) {
                SkyTimeOfDay.Dawn -> computeSunOrbitPosition(0.06f)
                SkyTimeOfDay.Dusk -> computeSunOrbitPosition(0.94f)
                else -> computeSunOrbitPosition(0.58f)
            }
        }
        val sunColor = when (timeOfDay) {
            SkyTimeOfDay.Dawn -> Color(0xFFFFCA9B)
            SkyTimeOfDay.Dusk -> Color(0xFFFFA266)
            else -> Color(0xFFFFF5D6)
        }
        val rayStrength = when {
            timeOfDay == SkyTimeOfDay.Day && condition == WeatherCondition.Clear -> 1.0f
            timeOfDay == SkyTimeOfDay.Day && condition == WeatherCondition.PartlyCloudy -> 0.58f
            timeOfDay == SkyTimeOfDay.Day && condition == WeatherCondition.Showers -> 0.68f
            (timeOfDay == SkyTimeOfDay.Dawn || timeOfDay == SkyTimeOfDay.Dusk) && condition == WeatherCondition.Clear -> 0.72f
            (timeOfDay == SkyTimeOfDay.Dawn || timeOfDay == SkyTimeOfDay.Dusk) && condition == WeatherCondition.PartlyCloudy -> 0.42f
            else -> 0.0f
        }
        val flareStrength = if (condition in setOf(WeatherCondition.Clear, WeatherCondition.PartlyCloudy) && timeOfDay != SkyTimeOfDay.Night) {
            if (condition == WeatherCondition.Clear) 1.0f else 0.50f
        } else 0.0f

        val twilightStrength = if (timeOfDay == SkyTimeOfDay.Dawn || timeOfDay == SkyTimeOfDay.Dusk) {
            when (condition) {
                WeatherCondition.Clear -> 1.0f
                WeatherCondition.PartlyCloudy -> 0.85f
                WeatherCondition.Cloudy, WeatherCondition.Showers -> 0.58f
                else -> 0.28f
            }
        } else 0.0f

        val cirrusStrength = when (timeOfDay) {
            SkyTimeOfDay.Day -> when (condition) {
                WeatherCondition.Clear -> 0.45f        // 快晴: 繊細な巻雲を控えめに添えるだけ
                WeatherCondition.PartlyCloudy -> 0.92f // 晴れ時々曇り: 巻雲＋立体積雲が豊かに広がる
                else -> 0.0f
            }
            SkyTimeOfDay.Dawn, SkyTimeOfDay.Dusk -> when (condition) {
                WeatherCondition.Clear -> 0.35f
                WeatherCondition.PartlyCloudy -> 0.65f
                else -> 0.0f
            }
            SkyTimeOfDay.Night -> 0.0f
        }

        val fogStrength = when (condition) {
            WeatherCondition.Fog -> 1.0f
            WeatherCondition.Drizzle -> 0.48f
            WeatherCondition.Snow -> 0.42f
            WeatherCondition.Rain -> 0.28f
            WeatherCondition.Showers -> 0.18f
            WeatherCondition.Thunderstorm -> 0.32f
            else -> 0.0f
        }
        val milkyWayStrength = if (timeOfDay == SkyTimeOfDay.Night && condition == WeatherCondition.Clear) 1.0f
        else if (timeOfDay == SkyTimeOfDay.Night && condition == WeatherCondition.PartlyCloudy) 0.36f
        else 0.0f

        // 単調増加する連続時間をそのまま渡し、長時間放置でも雲や巻雲が一気に巻き戻る（ジャンプする）現象を完全に防止する。
        shader.setFloatUniform("uResolution", width.coerceAtLeast(1f), height.coerceAtLeast(1f))
        shader.setFloatUniform("uTime", timeSeconds)
        shader.setFloatUniform("uSkyTop", palette.top.red, palette.top.green, palette.top.blue)
        shader.setFloatUniform("uSkyMid", palette.middle.red, palette.middle.green, palette.middle.blue)
        shader.setFloatUniform("uSkyBottom", palette.bottom.red, palette.bottom.green, palette.bottom.blue)
        shader.setFloatUniform("uHorizonGlow", palette.horizonGlow.red, palette.horizonGlow.green, palette.horizonGlow.blue)
        shader.setFloatUniform("uCloudLit", palette.cloudTopTint.red, palette.cloudTopTint.green, palette.cloudTopTint.blue)
        shader.setFloatUniform("uCloudShadow", palette.cloudBottomTint.red, palette.cloudBottomTint.green, palette.cloudBottomTint.blue)
        shader.setFloatUniform("uCloudCoverage", cloudCoverage)
        shader.setFloatUniform("uCloudDensity", cloudDensity * cloudReveal)
        shader.setFloatUniform("uCloudHeightBias", if (condition in setOf(WeatherCondition.Thunderstorm, WeatherCondition.Rain, WeatherCondition.Showers)) 0.04f else 0.0f)
        shader.setFloatUniform("uCloudEntranceOffset", cloudEntranceOffset)
        shader.setFloatUniform("uSunIntensity", sunIntensity * sunReveal)
        shader.setFloatUniform("uSunHaloReveal", sunHaloReveal)
        shader.setFloatUniform("uSunPos", sunX + sunOffsetX, sunY + sunOffsetY)
        shader.setFloatUniform("uSunColor", sunColor.red, sunColor.green, sunColor.blue)
        shader.setFloatUniform("uRayStrength", rayStrength * sunHaloReveal)
        shader.setFloatUniform("uFlareStrength", flareStrength * sunHaloReveal)
        shader.setFloatUniform("uTwilightStrength", twilightStrength)
        shader.setFloatUniform("uCirrusStrength", cirrusStrength * cloudReveal)
        shader.setFloatUniform("uFogStrength", fogStrength * cloudReveal)
        val (moonX, moonY) = computeMoonOrbitPosition(nightProgress ?: 0.58f)
        shader.setFloatUniform("uMilkyWayStrength", milkyWayStrength * milkyWayReveal)
        shader.setFloatUniform("uMoonIntensity", moonIntensity)
        shader.setFloatUniform("uMoonPos", moonX + moonOffsetX, moonY + moonOffsetY)
        shader.setFloatUniform("uLightningIntensity", lightningIntensity)
        shader.setFloatUniform("uLightningPos", lightningX, lightningY)
    }
}
