#version 330

uniform sampler2D InSampler;
uniform sampler2D DepthSampler;
in vec2 texCoord;
out vec4 fragColor;

layout(std140) uniform SurgeConfig {
    vec2 RayScale;
    float DepthA;
    float DepthB;
    float Time;
    float Returning;
    float Travel;
    float Speed;
};

float bell(float x) { return exp2(-x*x); }

void main() {
    vec2 size = vec2(textureSize(InSampler,0));
    vec2 pixel = 1.0 / size;
    vec2 aspect = vec2(size.x / size.y, 1.0);
    vec2 axis = texCoord - .5;
    vec2 p = axis * aspect;
    float t = Time;
    float dir = 1.0 - 2.0*Returning;
    float envelope = smoothstep(0.0,.09,t) * (1.0-smoothstep(.68,1.0,t));
    float dt = t - mix(.128,.59,Returning);
    float impulse = bell(dt / (dt < 0.0 ? .025 : .086));
    float pull = bell((dt+.059)/.052);
    float recoil = sin(38.0*dt)*exp(-max(dt,0.0)*11.0)*step(0.0,dt);
    float zoom = envelope*(.022*impulse - .012*pull + .013*recoil);

    // A continuous film in front of the camera. Do not differentiate the block depth:
    // otherwise each silhouette would split the film and leave a second, stationary edge.
    float v = clamp(Speed/3.6,0.0,1.0);
    float sweep = (Travel-.46)*1.32;
    float drift = dir*t;
    float y = p.y + .033*sin(5.6*p.x - 5.0*drift);
    float bow = .19*sin(3.7*y + 2.4*drift) + .052*sin(9.8*y - 6.2*drift + 1.4)
              + .015*sin(19.0*y + 4.1*p.x + 7.0*drift);
    float d = dir*(sweep - axis.x - bow);
    float width = .148 + .039*v + .019*sin(6.5*y-4.2*drift);
    float u = d/width;
    float swell = bell(u);
    float trough = bell((u-1.37)/.81);
    float tail = bell((u-2.12)/1.35);
    float ripple = sin(6.4*u + 3.2*y - 5.1*t + .56*sin(12.0*y + 6.0*t));
    float crossWave = sin(11.0*y + 4.7*p.x + 6.8*drift);
    float height = (.018 + .005*v) * (swell - .29*trough + .058*tail*ripple)
                 * (1.0 + .16*crossWave + .035*sin(20.0*y - 9.0*t));

    // Surface gradient in square pixels, Snell refraction at an air/water interface.
    vec2 slope = vec2(dFdx(height),dFdy(height))*size.y;
    vec3 normal = normalize(vec3(-slope,1.0));
    vec3 ray = normalize(vec3(axis*RayScale*.7,-1.0));
    vec3 wet = refract(ray,normal, .7519);
    vec3 resting = refract(ray,vec3(0,0,1), .7519);
    vec2 deflect = wet.xy/(-wet.z) - resting.xy/(-resting.z);
    vec2 margin = min(texCoord,1.0-texCoord);
    vec2 guard = smoothstep(vec2(0),vec2(.085),margin);
    vec2 bend = deflect * (.72+.14*v) * envelope / aspect;
    vec2 uv = texCoord + guard * (bend - axis*zoom);
    uv = clamp(uv,pixel*.5,1.0-pixel*.5);
    vec3 src = texture(InSampler,uv).rgb;

    // Read depth at the refracted position. Distance delays the soft lighting in the
    // world while the silhouettes themselves ride the same surface as the background.
    float depth = texture(DepthSampler,uv).r;
    float z = abs(DepthB)/max(abs(2.0*depth-1.0+DepthA),.00001);
    float range = z*length(vec3((uv*2.0-1.0)*RayScale,1.0));
    float sky = smoothstep(.99995,.999999,depth);
    float lag = .085*log2(1.0+.26*min(range,64.0));
    float wash = bell((d - dir*(lag-.095))/.237);
    float reflectedSky = bell((sweep + .86*axis.x + .55*y)/.365);
    float light = mix(wash,reflectedSky,sky);
    float surface = clamp(.68*swell + .35*trough + .21*tail,0.0,1.0);
    float tilt = dot(normal.xy,vec2(.55*dir,.83));
    float glint = smoothstep(.042,.19,tilt+.045*crossWave*surface);
    float focus = smoothstep(.045,.24,length(slope)) * (.6+.4*crossWave);
    vec3 tint = mix(vec3(.28,.87,1.0),vec3(1.0,.38,.23),Returning);
    vec3 pearl = mix(vec3(.92,.995,1.0),vec3(1.0,.84,.67),Returning);
    float lum = dot(src,vec3(.2126,.7152,.0722));
    vec3 color = src*(1.0-.14*pull-.10*trough-.065*surface);
    color = mix(color,tint*(.13+lum),surface*mix(.13,.23,Returning));
    color += src*(.27*light+.13*impulse+.105*focus);
    color += tint*light*(.043+.15*sky+.06*lum);
    color += pearl*(.25*glint+.076*focus)*(.45+.85*lum);
    vec3 hot = max(color-.82,vec3(0));
    color = min(color,vec3(.82)) + .18*(1.0-exp(-hot/.18));
    fragColor = vec4(mix(src,color,envelope),1.0);
}
