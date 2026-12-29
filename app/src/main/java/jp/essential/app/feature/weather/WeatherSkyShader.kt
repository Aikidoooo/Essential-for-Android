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
        uniform float uSunIntensity;
        uniform float2 uSunPos;
        uniform float3 uSunColor;
        uniform float uRayStrength;
        uniform float uFlareStrength;
        uniform float uTwilightStrength;
        uniform float uFogStrength;
        uniform float uMilkyWayStrength;
        uniform float uMoonIntensity;
        uniform float2 uMoonPos;
        uniform float uLightningIntensity;
        uniform float2 uLightningPos;

        float hash21(float2 p) {
            p = fract(p * float2(123.34, 456.21));
            p += dot(p, p + 45.32);
            return fract(p.x * p.y);
        }

        float noise(float2 p) {
            float2 i = floor(p);
            float2 f = fract(p);
            f = f * f * (3.0 - 2.0 * f);
            float a = hash21(i);
            float b = hash21(i + float2(1.0, 0.0));
            float c = hash21(i + float2(0.0, 1.0));
            float d = hash21(i + float2(1.0, 1.0));
            return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
        }

        // 近景主役雲用 4 オクターブ（5 オクターブ同等の立体感を低負荷で再現）
        float fbm4(float2 p) {
            float v = 0.0;
            float a = 0.54;
            mat2 rot = mat2(0.80, 0.60, -0.60, 0.80);
            for (int i = 0; i < 4; i++) {
                v += a * noise(p);
                p = rot * p * 2.06 + float2(11.3, 7.1);
                a *= 0.48;
            }
            return v;
        }

        // 遠景雲・ドメインワープ用 3 オクターブ（大幅省電力）
        float fbm3(float2 p) {
            float v = 0.0;
            float a = 0.56;
            mat2 rot = mat2(0.82, -0.57, 0.57, 0.82);
            for (int i = 0; i < 3; i++) {
                v += a * noise(p);
                p = rot * p * 2.04 + float2(4.7, 9.2);
                a *= 0.48;
            }
            return v;
        }

        float cloudNear(float2 uv, float depthScale, float speed, float timeOffset, float coverage) {
            float2 p = float2((uv.x - 0.5) * depthScale, (uv.y + uCloudHeightBias) * depthScale * 0.94);
            p.x += uTime * speed + timeOffset;
            float warp = fbm3(p * 0.52 + float2(uTime * speed * 0.25, 2.1));
            float base = fbm4(p + float2(warp * 0.62, -warp * 0.34));
            return smoothstep(coverage, coverage + 0.44, base);
        }

        float cloudFar(float2 uv, float depthScale, float speed, float timeOffset, float coverage) {
            float2 p = float2((uv.x - 0.5) * depthScale, (uv.y + uCloudHeightBias) * depthScale * 0.94);
            p.x += uTime * speed + timeOffset;
            float base = fbm3(p + float2(0.4, -0.2));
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
                float neb = fbm4(mr * float2(4.0, 8.2) + float2(3.1, 1.7));
                float dust = smoothstep(0.40, 0.68, fbm3(mr * float2(6.8, 13.5) + float2(8.4, 2.9)));
                float mw = bandEnv * smoothstep(0.26, 0.80, neb) * (1.0 - dust * 0.64);
                // 銀河中心（やや右寄りの暖かな琥珀コア）
                float cDist = length((mr - float2(0.08, 0.01)) * float2(2.6, 5.2));
                float coreWarm = exp(-(cDist * cDist));
                sky += float3(0.42, 0.58, 0.98) * mw * uMilkyWayStrength * 0.34;
                sky += float3(0.92, 0.72, 0.58) * mw * coreWarm * uMilkyWayStrength * 0.24;
                sky += float3(0.78, 0.86, 1.0) * bandEnv * pow(max(neb, 0.0), 2.4) * uMilkyWayStrength * 0.18;
            }

            // 3) 太陽（光学 Mie 前方散乱＋多重コロナ＋滑らかな溶け込みディスク＋朝夕地平線照り）
            float2 sunP = float2((uSunPos.x - 0.5) * aspect, uSunPos.y);
            float2 toSun = p - sunP;
            float sunDist = length(toSun);
            if (uSunIntensity > 0.001) {
                // 物理的な逆減衰に近い光学グレアで、太陽円盤から空へ段差なく溶け出すようにする。
                float glare = (0.0155 / (sunDist * sunDist * 26.0 + 0.022)) * 0.44;
                float wideHalo = exp(-sunDist * 2.7) * 0.22;
                float midCorona = exp(-sunDist * 8.5) * 0.28;
                float tightCorona = exp(-sunDist * 21.0) * 0.46;
                sky += uSunColor * (wideHalo + midCorona) * uSunIntensity;
                sky += mix(uSunColor, float3(1.0, 0.99, 0.96), 0.58) * (tightCorona + glare) * uSunIntensity;

                // 朝夕は太陽の真下の地平線帯へ温かい散乱光を集め、空全体と一体化する。
                if (uTwilightStrength > 0.001) {
                    float dxH = (uv.x - uSunPos.x) / 0.34;
                    float dyH = (uv.y - max(uSunPos.y + 0.08, 0.44)) / 0.16;
                    sky += uSunColor * exp(-(dxH * dxH + dyH * dyH)) * uTwilightStrength * 0.34;
                }

                // 輪郭の硬い円盤（ステッカー感）を廃し、強烈な光芯として空へ自然に融和させる。
                float coreR = 0.032;
                float coreSoft = exp(-(sunDist * sunDist) / (coreR * coreR * 0.62));
                float coreCrisp = smoothstep(coreR * 1.15, coreR * 0.32, sunDist);
                float3 coreColor = mix(uSunColor * float3(1.0, 0.88, 0.72), float3(1.0, 0.995, 0.97), coreSoft);
                sky = mix(sky, coreColor, clamp((coreCrisp * 0.82 + coreSoft * 0.42) * uSunIntensity, 0.0, 0.98));

                if (uRayStrength > 0.001) {
                    float ang = atan(toSun.y, toSun.x);
                    float beamNoise = 0.5 + 0.5 * sin(ang * 7.0 + uTime * 0.28 + fbm3(float2(ang * 2.0, uTime * 0.14)) * 1.6);
                    float radialFade = smoothstep(0.038, 0.20, sunDist) * smoothstep(0.92, 0.16, sunDist);
                    float lowerMask = smoothstep(-0.08, 0.88, sin(ang)) * radialFade;
                    float rays = pow(max(beamNoise, 0.0), 4.6) * lowerMask * exp(-sunDist * 1.8);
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
            float2 moonP = float2((uMoonPos.x - 0.5) * aspect, uMoonPos.y);
            float moonDist = length(p - moonP);
            if (uMoonIntensity > 0.001) {
                float mWide = exp(-moonDist * 3.1) * 0.15;
                float mMid = exp(-moonDist * 8.2) * 0.22;
                float mTight = exp(-moonDist * 20.5) * 0.26;
                float mRim = exp(-(moonDist - 0.088) * (moonDist - 0.088) / 0.0028) * 0.065;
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

                // 近景・主役層（4オクターブ＋3段階自己遮蔽）
                float covNear = mix(0.72, 0.18, uCloudCoverage);
                float dNear = cloudNear(perspUv, 1.85, 0.28, 11.4, covNear);
                float dNearLit = cloudFar(perspUv + lightDir * 1.6, 1.85, 0.28, 11.4, covNear);

                float litDiff = (dNear - dNearLit) * 2.9;
                float selfShadow = clamp(0.24 + litDiff + smoothstep(0.34, -0.02, uv.y) * 0.38, 0.06, 1.0);
                float rimLight = exp(-sunDist * 4.4) * (1.0 - dNear * 0.72) * smoothstep(0.08, 0.65, dNear) * uSunIntensity;
                float moonRimLight = exp(-moonDist * 4.6) * (1.0 - dNear * 0.68) * smoothstep(0.08, 0.66, dNear) * uMoonIntensity;
                float3 nearColor = mix(uCloudShadow, uCloudLit, selfShadow);
                nearColor += uSunColor * rimLight * 0.42;
                nearColor += float3(0.76, 0.86, 1.0) * moonRimLight * 0.34;

                // 朝夕のマジックアワー下面照光（雲の腹が茜〜琥珀に燃える）
                if (uTwilightStrength > 0.001) {
                    float underLit = smoothstep(0.10, 0.42, uv.y) * (1.0 - selfShadow * 0.72) * dNear;
                    nearColor += float3(1.0, 0.56, 0.36) * underLit * uTwilightStrength * 0.28;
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

            // 5) 3D ボリューメトリック渦霧・雲海
            if (uFogStrength > 0.001) {
                float2 fUv1 = float2(uv.x * 2.0 + uTime * 0.20, uv.y * 3.2);
                float2 fUv2 = float2(uv.x * 3.1 - uTime * 0.13 + 4.3, uv.y * 4.5 + 1.9);
                float f1 = fbm3(fUv1);
                float f2 = fbm3(fUv2);
                float fogMask = smoothstep(0.06, 0.94, uv.y) * smoothstep(0.26, 0.82, f1 * 0.60 + f2 * 0.48);
                float lowMist = smoothstep(0.34, 1.0, uv.y) * (0.35 + 0.65 * f2);
                float3 fogColor = mix(uSkyBottom, uCloudLit, 0.58);
                sky = mix(sky, fogColor, clamp((fogMask * 0.62 + lowMist * 0.34) * uFogStrength, 0.0, 0.78));
            }

            // 6) ごく繊細なシネマティック・ビネット & バンディング防止ディザー
            float vig = smoothstep(0.95, 0.22, length((uv - 0.5) * float2(1.05, 0.88)));
            sky *= mix(0.84, 1.0, vig);
            sky += (hash21(fragCoord) - 0.5) * (1.0 / 255.0);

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
    ) {
        val cloudCoverage = when (condition) {
            WeatherCondition.Clear -> when (timeOfDay) {
                SkyTimeOfDay.Night -> 0.06f
                else -> 0.20f
            }
            WeatherCondition.PartlyCloudy -> 0.48f
            WeatherCondition.Cloudy -> 0.76f
            WeatherCondition.Fog -> 0.66f
            WeatherCondition.Drizzle -> 0.78f
            WeatherCondition.Rain -> 0.86f
            WeatherCondition.Showers -> 0.74f // にわか雨は雲間から淡い光が漏れる
            WeatherCondition.Thunderstorm -> 0.94f
            WeatherCondition.Snow -> 0.72f
        }
        val cloudDensity = when (condition) {
            WeatherCondition.Clear -> when (timeOfDay) {
                SkyTimeOfDay.Night -> 0.06f
                else -> 0.38f
            }
            WeatherCondition.PartlyCloudy -> 0.78f
            WeatherCondition.Cloudy -> 0.96f
            WeatherCondition.Fog -> 0.80f
            WeatherCondition.Drizzle -> 0.88f
            WeatherCondition.Rain -> 0.98f
            WeatherCondition.Showers -> 0.90f
            WeatherCondition.Thunderstorm -> 1.00f
            WeatherCondition.Snow -> 0.88f
        }
        val sunIntensity = when (condition) {
            WeatherCondition.Clear -> when (timeOfDay) {
                SkyTimeOfDay.Day -> 1.00f
                SkyTimeOfDay.Dawn, SkyTimeOfDay.Dusk -> 0.94f
                SkyTimeOfDay.Night -> 0.0f
            }
            WeatherCondition.PartlyCloudy -> when (timeOfDay) {
                SkyTimeOfDay.Day -> 0.82f
                SkyTimeOfDay.Dawn, SkyTimeOfDay.Dusk -> 0.74f
                SkyTimeOfDay.Night -> 0.0f
            }
            WeatherCondition.Showers -> if (timeOfDay != SkyTimeOfDay.Night) 0.42f else 0.0f
            WeatherCondition.Cloudy, WeatherCondition.Fog -> when (timeOfDay) {
                SkyTimeOfDay.Dawn, SkyTimeOfDay.Dusk -> 0.32f
                SkyTimeOfDay.Day -> 0.24f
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
            timeOfDay == SkyTimeOfDay.Day && condition in setOf(WeatherCondition.Clear, WeatherCondition.PartlyCloudy) ->
                if (condition == WeatherCondition.Clear) 1.0f else 0.72f
            timeOfDay == SkyTimeOfDay.Day && condition == WeatherCondition.Showers -> 0.55f
            (timeOfDay == SkyTimeOfDay.Dawn || timeOfDay == SkyTimeOfDay.Dusk) && condition in setOf(WeatherCondition.Clear, WeatherCondition.PartlyCloudy) -> 0.58f
            else -> 0.0f
        }
        val flareStrength = if (condition in setOf(WeatherCondition.Clear, WeatherCondition.PartlyCloudy) && timeOfDay != SkyTimeOfDay.Night) {
            if (condition == WeatherCondition.Clear) 1.0f else 0.65f
        } else 0.0f

        val twilightStrength = if (timeOfDay == SkyTimeOfDay.Dawn || timeOfDay == SkyTimeOfDay.Dusk) {
            when (condition) {
                WeatherCondition.Clear, WeatherCondition.PartlyCloudy -> 1.0f
                WeatherCondition.Cloudy, WeatherCondition.Showers -> 0.65f
                else -> 0.30f
            }
        } else 0.0f

        val fogStrength = when (condition) {
            WeatherCondition.Fog -> 1.0f
            WeatherCondition.Drizzle -> 0.34f
            WeatherCondition.Rain, WeatherCondition.Showers -> 0.26f
            WeatherCondition.Thunderstorm -> 0.30f
            WeatherCondition.Snow -> 0.38f
            else -> 0.0f
        }
        val milkyWayStrength = if (timeOfDay == SkyTimeOfDay.Night && condition == WeatherCondition.Clear) 1.0f
        else if (timeOfDay == SkyTimeOfDay.Night && condition == WeatherCondition.PartlyCloudy) 0.42f
        else 0.0f

        shader.setFloatUniform("uResolution", width.coerceAtLeast(1f), height.coerceAtLeast(1f))
        shader.setFloatUniform("uTime", timeSeconds)
        shader.setFloatUniform("uSkyTop", palette.top.red, palette.top.green, palette.top.blue)
        shader.setFloatUniform("uSkyMid", palette.middle.red, palette.middle.green, palette.middle.blue)
        shader.setFloatUniform("uSkyBottom", palette.bottom.red, palette.bottom.green, palette.bottom.blue)
        shader.setFloatUniform("uHorizonGlow", palette.horizonGlow.red, palette.horizonGlow.green, palette.horizonGlow.blue)
        shader.setFloatUniform("uCloudLit", palette.cloudTopTint.red, palette.cloudTopTint.green, palette.cloudTopTint.blue)
        shader.setFloatUniform("uCloudShadow", palette.cloudBottomTint.red, palette.cloudBottomTint.green, palette.cloudBottomTint.blue)
        shader.setFloatUniform("uCloudCoverage", cloudCoverage)
        shader.setFloatUniform("uCloudDensity", cloudDensity)
        shader.setFloatUniform("uCloudHeightBias", if (condition in setOf(WeatherCondition.Thunderstorm, WeatherCondition.Rain, WeatherCondition.Showers)) 0.04f else 0.0f)
        shader.setFloatUniform("uSunIntensity", sunIntensity)
        shader.setFloatUniform("uSunPos", sunX, sunY)
        shader.setFloatUniform("uSunColor", sunColor.red, sunColor.green, sunColor.blue)
        shader.setFloatUniform("uRayStrength", rayStrength)
        shader.setFloatUniform("uFlareStrength", flareStrength)
        shader.setFloatUniform("uTwilightStrength", twilightStrength)
        shader.setFloatUniform("uFogStrength", fogStrength)
        val (moonX, moonY) = computeMoonOrbitPosition(nightProgress ?: 0.58f)
        shader.setFloatUniform("uMilkyWayStrength", milkyWayStrength)
        shader.setFloatUniform("uMoonIntensity", moonIntensity)
        shader.setFloatUniform("uMoonPos", moonX, moonY)
        shader.setFloatUniform("uLightningIntensity", lightningIntensity)
        shader.setFloatUniform("uLightningPos", lightningX, lightningY)
    }
}
