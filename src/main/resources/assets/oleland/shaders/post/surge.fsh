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

// Relative depth keeps a stone outline equally crisp at different view distances.
float silhouette(vec2 sampleAt, float centerDepth, float scale) {
    float other = texture(DepthSampler, clamp(sampleAt, vec2(.0001), vec2(.9999))).r;
    return smoothstep(.09, .44, abs(other - centerDepth) * scale);
}

void main() {
    vec2 uv = texCoord;
    vec2 ray = (uv * 2.0 - 1.0) * RayScale;
    float t = Time;
    float back = Returning;
    float envelope = smoothstep(0.0, .064, t) * (1.0 - smoothstep(.64, 1.0, t));
    float hit = mix(.128, .59, back);
    float dt = t - hit;
    float impact = bell(dt / (dt < 0.0 ? .019 : .067));
    float pull = bell((dt+.055)/.043);
    float recoil = sin(46.0*dt) * exp(-max(dt,0.0)*12.0) * step(0.0,dt);
    vec2 axis = uv - .5;
    float zoom = envelope * (.037*impact - .022*pull + .021*recoil);
    vec2 base = uv - axis * zoom + vec2(.0024,.0031)*recoil*envelope;
    vec2 halfPixel = .5 / vec2(textureSize(InSampler,0));
    base = clamp(base,halfPixel,1.0-halfPixel);

    // An oblique sheet cutting through the depth field. Its intersection bends round
    // silhouettes rather than continuing as a straight stripe across their faces.
    float depth = texture(DepthSampler, base).r;
    float z = abs(DepthB) / max(abs(2.0*depth - 1.0 + DepthA), .00001);
    float distanceToEye = z * sqrt(1.0 + dot(ray,ray));
    float r = length(ray);
    float range = log2(1.0 + .42*distanceToEye);
    float farField = smoothstep(9.0, 44.0, distanceToEye);
    float lateral = .55*axis.x + .19*axis.y + .18*dot(axis,axis);
    float arrival = .185 + .146*range + lateral*(1.0-.81*farField);
    arrival += .018*sin(ray.x*4.1 + ray.y*2.3);
    // The reflection on the sky crosses the horizon from the opposite side.
    float sky = smoothstep(.99995, .999999, depth);
    float skyArrival = .38 - .54*axis.x - .29*axis.y + .23*axis.x*axis.x;
    arrival = mix(min(arrival, 1.03), skyArrival, sky);
    float phase = (Travel - arrival) * (1.0-2.0*back);
    float edge = smoothstep(.002,.045,fwidth(arrival));
    vec2 tap = max(2.0*halfPixel, .0032*halfPixel/halfPixel.y);
    float scale = 2.0 / max(abs(2.0*depth-1.0+DepthA), .0001);
    float outline = silhouette(base + vec2(tap.x,0),depth,scale)
                  + silhouette(base - vec2(tap.x,0),depth,scale)
                  + silhouette(base + vec2(0,tap.y),depth,scale)
                  + silhouette(base - vec2(0,tap.y),depth,scale);
    float glint = min(1.0, .72*outline + .55*edge) * bell((phase-.022)/.123);
    float velocity = min(1.0,Speed/3.5);
    float width = .013 + .021*velocity + .011*sky;
    float front = bell(phase/width);
    float glow = bell(phase/(.073+.055*velocity+.065*sky));
    float wake = bell((phase-.095)/.205);
    float rim = bell((phase-.072)/.018);
    float bend = (.015*front - .009*rim + .006*glow) * envelope;
    vec2 sampleUV = base + (axis+vec2(.32,-.075))*bend*(1.0-2.0*back);
    vec2 spread = axis*envelope*(.005*glow + .002*impact);
    vec3 src = texture(InSampler,clamp(sampleUV,halfPixel,1.0-halfPixel)).rgb;
    src.r = texture(InSampler,clamp(sampleUV+spread,halfPixel,1.0-halfPixel)).r;
    src.b = texture(InSampler,clamp(sampleUV-spread,halfPixel,1.0-halfPixel)).b;

    // Let the material show through the coloured wake. The thin hot core leads a soft shoulder.
    vec3 hue = mix(vec3(.23,.88,1.0),vec3(1.0,.13,.054),back);
    vec3 white = mix(vec3(1.0,.997,.95),vec3(1.0,.78,.56),back);
    float luma = dot(src,vec3(.2126,.7152,.0722));
    float shade = (.035 + .24*pull + .12*min(1.0,r*r)*(.55+impact))*(1.0-smoothstep(.49,.83,t));
    vec3 color = src * (1.0 - shade);
    color = mix(color, hue*(.07+1.04*luma), wake*mix(.13,.54,back));
    float shine = glow*(.17+.31*sky) + .13*rim + .09*impact;
    color += hue*shine*(.55+.75*luma);
    color += white*((.62-.51*sky)*front + .085*impact)*(.67+.61*luma);
    color += mix(white,hue,.18) * glint * (.57 + .19*glow);
    color *= 1.0 - .16*bell((phase+.049)/.026)*(1.0-sky);
    color += src * (.39*glow + .19*impact);
    // Soft roll-off keeps the texture in the brightest part of the travelling crest.
    vec3 hot = max(color-.78,vec3(0));
    color = min(color,vec3(.78)) + .22*(1.0-exp(-hot/.22));
    fragColor = vec4(mix(src,color,envelope),1.0);
}
