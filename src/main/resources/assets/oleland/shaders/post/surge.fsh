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
    float zoom = envelope*(.019*impulse - .010*pull + .010*recoil);

    // The pressure front expands through the world, not across the window.
    // Compress distance so the first few blocks and the horizon both get time.
    float v = clamp(Speed/3.6,0.0,1.0);
    float drift = dir*t;
    vec2 view = axis * 2.0 * RayScale;
    float depth = texture(DepthSampler,texCoord).r;
    float z = abs(DepthB)/max(abs(2.0*depth-1.0+DepthA),.00001);
    float distanceToEye = z * length(vec3(view,1.0));
    float sky = smoothstep(.99995,.999999,depth);
    float radius = length(view);
    float shore = .935 - .25*min(1.6,radius) + .045*view.y;
    float arrival = .042 + .178*log2(1.0+.56*min(distanceToEye,75.0));
    arrival = mix(arrival,shore,max(sky,smoothstep(36.0,110.0,distanceToEye)));
    float fold = sin(7.1*p.y + 3.0*drift)*cos(6.0*p.x-1.7*drift);
    float crossWave = sin(13.0*p.y-5.1*drift+2.4*sin(6.8*p.x+2.0*drift));
    float phase = dir*(Travel - arrival - .022*fold - .009*crossWave);
    float width = .080 + .028*v;
    float u = phase/width;
    float swell = bell(u);
    float trough = bell((u-1.30)/.85);
    float tail = bell((u-2.05)/1.42);

    // The projected water surface stays continuous across depth discontinuities.
    // Its rim runs from the periphery to the vanishing point on entry, reversing on exit.
    vec2 q = p + vec2(.026*sin(8.0*p.y-3.0*drift),.028*cos(7.0*p.x+4.0*drift));
    float rho = sqrt(dot(q,q)+.0036);
    float screenArrival = .14 + .82*exp(-2.18*rho) + .036*fold;
    float water = dir*(Travel-screenArrival)/(.146+.035*v);
    float ripple = sin(5.9*water+2.0*crossWave-4.3*t);
    float height = (.016+.004*v)*(bell(water)-.27*bell((water-1.38)/.87)
                 + .048*bell((water-2.1)/1.4)*ripple)*(1.0+.12*crossWave);
    vec2 slope = vec2(dFdx(height),dFdy(height))*size.y;
    // Local refraction follows each surface's own arrival. Avoid taking derivatives
    // across walls and large depth jumps, which would produce bright seams.
    vec2 radial = q / rho;
    slope = slope*(.55+.38*swell) + radial*dir*(.10*u*swell-.039*trough);
    slope *= inversesqrt(1.0 + 14.0*dot(slope,slope));
    vec3 normal = normalize(vec3(-slope,1.0));
    vec3 ray = normalize(vec3(axis*RayScale*.7,-1.0));
    vec3 wet = refract(ray,normal, .7519);
    vec3 resting = refract(ray,vec3(0,0,1), .7519);
    vec2 deflect = wet.xy/(-wet.z) - resting.xy/(-resting.z);
    vec2 margin = min(texCoord,1.0-texCoord);
    vec2 guard = smoothstep(vec2(0),vec2(.085),margin);
    vec2 bend = deflect * (.64+.12*v) * envelope / aspect;
    vec2 uv = texCoord + guard * (bend - axis*zoom);
    uv = clamp(uv,pixel*.5,1.0-pixel*.5);
    vec3 src = texture(InSampler,uv).rgb;

    // Soft light travels along the refracted floor, walls and ceiling together.
    float sampleDepth = texture(DepthSampler,uv).r;
    float sampleZ = abs(DepthB)/max(abs(2.0*sampleDepth-1.0+DepthA),.00001);
    float range = sampleZ*length(vec3((uv*2.0-1.0)*RayScale,1.0));
    float farMix = max(smoothstep(.99995,.999999,sampleDepth),smoothstep(36.0,110.0,range));
    float across = mix(.042+.178*log2(1.0+.56*min(range,75.0)),shore,farMix);
    float d = dir*(Travel-across-.022*fold-.009*crossWave);
    float wash = bell(d/(.070+.023*v+.084*farMix));
    float light = wash*(.73+.11*crossWave);
    float surface = .58*bell((d-.062)/.135) + .18*tail;
    float tilt = dot(normal.xy,vec2(.28*dir,.96));
    float glint = smoothstep(.032,.17,tilt+.029*crossWave*surface);
    float focus = smoothstep(.045,.20,length(slope)) * (.6+.4*crossWave);
    vec3 tint = mix(vec3(.18,.84,1.0),vec3(1.0,.22,.12),Returning);
    vec3 pearl = mix(vec3(.91,.99,1.0),vec3(1.0,.81,.63),Returning);
    float lum = dot(src,vec3(.2126,.7152,.0722));
    vec3 color = src*(1.0-.145*pull-.087*trough-.08*surface-.07*bell((d+.087)/.062));
    color = mix(color,tint*(.11+lum),surface*mix(.32,.55,Returning));
    color += src*(.34*light+.115*impulse+.09*focus);
    color += tint*light*(.14+.095*farMix+.09*lum);
    color += pearl*(.185*glint+.062*focus+.094*wash)*(.45+.85*lum);
    vec3 hot = max(color-.82,vec3(0));
    color = min(color,vec3(.82)) + .18*(1.0-exp(-hot/.18));
    fragColor = vec4(mix(src,color,envelope),1.0);
}
