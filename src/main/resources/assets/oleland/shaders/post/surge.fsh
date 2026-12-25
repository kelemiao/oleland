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
    float Pad0;
    float Pad1;
};

float bell(float x) { return exp2(-x*x); }

void main() {
    vec2 uv = texCoord;
    vec2 ray = (uv * 2.0 - 1.0) * RayScale;
    float t = Time;
    float back = Returning;
    float envelope = smoothstep(0.0, .085, t) * (1.0 - smoothstep(.67, 1.0, t));
    float hit = mix(.128, .59, back);
    float impact = bell((t-hit)/.053);
    float pull = bell((t-hit+.074)/.052);
    float recoil = sin(39.0*(t-hit)) * exp(-max(t-hit,0.0)*13.0) * step(hit,t);
    vec2 axis = uv - .5;
    float zoom = envelope * (.048*impact - .016*pull + .019*recoil);
    vec2 base = uv - axis * zoom + vec2(.0011,.0034)*recoil*envelope;

    // Intersect a pressure front with visible world surfaces, using this frame's actual projection.
    float depth = texture(DepthSampler, base).r;
    float z = abs(DepthB) / max(abs(2.0*depth - 1.0 + DepthA), .00001);
    float distanceToEye = z * sqrt(1.0 + dot(ray,ray));
    float sky = smoothstep(.999965, .999999, depth);
    float arrival = .085 + .128*log2(1.0 + .48*distanceToEye);
    // Bring an unbounded horizon into the same short sweep, including open sky.
    float r = length(ray);
    float farArrival = .68 - .19*min(r,1.65) + .095*ray.y;
    arrival = mix(arrival, farArrival, max(sky,smoothstep(24.0,100.0,distanceToEye)));
    arrival += .013*sin(ray.x*4.1 + ray.y*2.3) + .014*ray.x;
    float phase = mix(t, .78 - .99*t, back) - arrival;
    float front = bell(phase/.012);
    float glow = bell(phase/.060);
    float wake = bell((phase-.088)/.19);
    float rim = bell((phase-.044)/.009);
    float edge = clamp(length(vec2(dFdx(arrival),dFdy(arrival))) * 44.0,0.0,1.0);
    float bend = (.012*front - .008*rim + .004*glow) * envelope;
    vec2 sampleUV = base + axis*bend*(1.0-2.0*back);
    vec2 spread = axis*envelope*(.0045*glow + .003*impact);
    vec2 halfPixel = .5 / vec2(textureSize(InSampler,0));
    vec3 src = texture(InSampler,clamp(sampleUV,halfPixel,1.0-halfPixel)).rgb;
    src.r = texture(InSampler,clamp(sampleUV+spread,halfPixel,1.0-halfPixel)).r;
    src.b = texture(InSampler,clamp(sampleUV-spread,halfPixel,1.0-halfPixel)).b;

    // Let the material show through the coloured wake. The thin hot core leads a soft shoulder.
    vec3 hue = mix(vec3(.12,.78,1.0),vec3(1.0,.119,.055),back);
    vec3 white = mix(vec3(.76,.975,1.0),vec3(1.0,.69,.45),back);
    float luma = dot(src,vec3(.2126,.7152,.0722));
    float shade = .13 + .23*pull + .16*min(1.0,r*r);
    vec3 color = src * (1.0 - shade);
    float stained = mix(wake, bell((phase+.11)/.19),back);
    color = mix(color, hue * (.08+1.05*luma), stained*mix(.34,.64,back));
    color += hue*(.30*glow+.09*rim+.11*impact)*(.55+.7*luma);
    color += white*(.61*front+.24*glow*edge+.12*impact)*(.70+.55*luma);
    color += white*.075*rim;
    color *= 1.0 - .14*bell((phase+.036)/.019);
    color += src * (.34*glow + .20*impact);
    // Soft roll-off keeps the texture in the brightest part of the travelling crest.
    vec3 hot = max(color-.78,vec3(0));
    color = min(color,vec3(.78)) + .22*(1.0-exp(-hot/.22));
    fragColor = vec4(mix(src,color,envelope),1.0);
}
