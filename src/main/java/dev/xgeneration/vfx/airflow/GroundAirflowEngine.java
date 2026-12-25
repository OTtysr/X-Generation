package dev.xgeneration.vfx.airflow;

/**
 * Ground-hugging airflow and dust-transport solver used by ground-effect VFX.
 *
 * <p>The model is deliberately engine-agnostic: it operates on metres (Minecraft blocks) and
 * seconds and knows nothing about wings. A caller supplies a local terrain heightfield, adds
 * downward jets / ground-parallel jets / impact rings in world space, and steps the solver.
 * Dust clouds then emerge from the flow instead of being scripted.</p>
 *
 * <p>Numerics follow the stable-fluids family (Stam, "Real-Time Fluid Dynamics for Games", 1999)
 * and the GPU Gems 3 real-time fluid pipeline (Crane, Llamas &amp; Tariq, 2007): add forces,
 * semi-Lagrangian self-advection, vorticity confinement, pressure projection, then scalar
 * advection. Sub-grid turbulence is injected as divergence-free curl noise (Bridson, Houriham
 * &amp; Nordenstam, SIGGRAPH 2007). Dust is lifted where surface wind exceeds a saltation
 * threshold and the emission scales with excess wind (Kok et al., "The physics of wind-blown
 * sand and dust", Rep. Prog. Phys. 2012; rotor-wash dust transport: NASA brownout VPM models,
 * Caprace et al. 2024). The 2.5D shallow layer is intentional: rotor/wing wash is a wall jet,
 * so most of its transport happens in the few decimetres above the ground, and that is where a
 * coarse 3D solve would spend all its resolution on empty air.</p>
 *
 * <p>All horizontal velocities are in blocks/second (1 block = 1 m), grid cells are square, and
 * the grid is recentred on the active emitter by shifting the arrays by whole cells. The shift
 * keeps every cell at its world position, so dust puffs stay where they were deposited and a
 * moving emitter naturally leaves a wake behind. Uniform flow is available for actual ambient
 * wind, not for faking that wake.</p>
 */
public final class GroundAirflowEngine {
    public static final int DEFAULT_N = 40;
    public static final double DEFAULT_EXTENT = 8.0;
    private static final float MAX_SPEED = 2.0f;          // blocks/s; keeps wash readable instead of explosive
    private static final float AIR_DAMP = 1.25f;          // 1/s, turbulent surface drag on the shallow layer
    private static final float DUST_LIFE = 1.15f;         // s, settling / dilution e-fold
    private static final float MAX_DENSITY = 1.30f;
    private static final int PRESSURE_ITERS = 12;
    private static final float VORTICITY = 0.24f;
    private static final float DUST_GAIN = 0.14f;
    private static final float IMPULSE = 0.13f;         // converts a requested jet speed into per-tick momentum
    private static final float LIFT_GAIN = 0.9f;        // direct impingement lofting while a jet passes over a cell
    private static final float WIND_IMPULSE = 0.045f;
    private static final int PALE = 0xE9DFCF;

    private final int n;
    private final double extent;
    private final double cell;

    private final float[] u, v, uTmp, vTmp;
    private final float[] pressure, divergence, curl, curlMag;
    private final float[] density, densityTmp, liftSource;
    private final float[] groundY, erodibility, threshold;
    private final int[] color;
    private final boolean[] valid;

    private double centerX, centerZ;
    private double referenceY;
    private double totalDust, maxSpeed, meanRadius, maxRadius;
    private double minGround = Double.NaN, maxGround = Double.NaN;
    private int averageColor = PALE;
    private int validCells;

    public GroundAirflowEngine() {
        this(DEFAULT_N, DEFAULT_EXTENT);
    }

    public GroundAirflowEngine(int n, double extent) {
        if (n < 8 || extent <= 0) throw new IllegalArgumentException("grid too small");
        this.n = n;
        this.extent = extent;
        this.cell = extent / n;
        int size = n * n;
        u = new float[size]; v = new float[size];
        uTmp = new float[size]; vTmp = new float[size];
        pressure = new float[size]; divergence = new float[size];
        curl = new float[size]; curlMag = new float[size];
        density = new float[size]; densityTmp = new float[size]; liftSource = new float[size];
        groundY = new float[size]; erodibility = new float[size]; threshold = new float[size];
        color = new int[size]; valid = new boolean[size];
    }

    public int size() { return n; }
    public double extent() { return extent; }
    public double cellSize() { return cell; }
    public double centerX() { return centerX; }
    public double centerZ() { return centerZ; }
    public double referenceY() { return referenceY; }
    public double totalDust() { return totalDust; }
    public double maxSpeed() { return maxSpeed; }
    public double meanRadius() { return meanRadius; }
    public double maxRadius() { return maxRadius; }
    public int averageColor() { return averageColor; }
    public double minGround() { return Double.isNaN(minGround) ? referenceY : minGround; }
    public double maxGround() { return Double.isNaN(maxGround) ? referenceY : maxGround; }
    public int validCells() { return validCells; }

    public double worldX(int ix) { return centerX + (ix - (n - 1) * 0.5) * cell; }
    public double worldZ(int iz) { return centerZ + (iz - (n - 1) * 0.5) * cell; }
    public int index(int ix, int iz) { return ix + iz * n; }
    public boolean valid(int ix, int iz) { return valid[index(ix, iz)]; }
    public float groundAt(int ix, int iz) { return groundY[index(ix, iz)]; }
    public float densityAt(int ix, int iz) { return density[index(ix, iz)]; }
    public float speedAt(int ix, int iz) { return (float) Math.hypot(u[index(ix, iz)], v[index(ix, iz)]); }
    public float velocityXAt(int ix, int iz) { return u[index(ix, iz)]; }
    public float velocityZAt(int ix, int iz) { return v[index(ix, iz)]; }
    public int colorAt(int ix, int iz) { return color[index(ix, iz)]; }

    public void clear() {
        java.util.Arrays.fill(u, 0); java.util.Arrays.fill(v, 0);
        java.util.Arrays.fill(density, 0); java.util.Arrays.fill(liftSource, 0);
        java.util.Arrays.fill(valid, false);
        totalDust = maxSpeed = meanRadius = maxRadius = 0;
        minGround = maxGround = Double.NaN;
        validCells = 0;
        averageColor = PALE;
    }

    /**
     * Moves the simulation window so it is centred on the requested world position. Data is
     * shifted by whole cells so existing puffs are retained relative to the emitter; a jump
     * larger than half a grid clears the field (teleport / dimension change).
     */
    public void beginTerrain(double worldCenterX, double worldCenterZ, double referenceY) {
        double di = (worldCenterX - centerX) / cell;
        double dj = (worldCenterZ - centerZ) / cell;
        int shiftI = (int) Math.round(di);
        int shiftJ = (int) Math.round(dj);
        if (shiftI != 0 || shiftJ != 0) {
            if (Math.abs(shiftI) >= n / 2 || Math.abs(shiftJ) >= n / 2) {
                clear();
                centerX = worldCenterX;
                centerZ = worldCenterZ;
            } else {
                shiftField(u, shiftI, shiftJ);
                shiftField(v, shiftI, shiftJ);
                shiftField(density, shiftI, shiftJ);
                shiftField(liftSource, shiftI, shiftJ);
                centerX += shiftI * cell;
                centerZ += shiftJ * cell;
            }
        }
        this.referenceY = referenceY;
    }

    private void shiftField(float[] a, int si, int sj) {
        float[] copy = a.clone();
        java.util.Arrays.fill(a, 0f);
        for (int iz = 0; iz < n; iz++) {
            int oz = iz + sj;
            if (oz < 0 || oz >= n) continue;
            for (int ix = 0; ix < n; ix++) {
                int ox = ix + si;
                if (ox < 0 || ox >= n) continue;
                a[ix + iz * n] = copy[ox + oz * n];
            }
        }
    }

    /** Supplies one cell of terrain in the current window. Invalid cells are obstacles or voids. */
    public void setTerrainCell(int ix, int iz, boolean isValid, double height, double erode,
                               double saltationThreshold, int rgb) {
        int idx = ix + iz * n;
        valid[idx] = isValid;
        if (!isValid) {
            groundY[idx] = 0f;
            erodibility[idx] = 0f;
            u[idx] = 0f; v[idx] = 0f;
            density[idx] = 0f; liftSource[idx] = 0f;
            return;
        }
        groundY[idx] = (float) height;
        erodibility[idx] = (float) Math.max(0.05, erode);
        threshold[idx] = (float) Math.max(0.12, saltationThreshold);
        color[idx] = rgb;
    }

    /** Recomputes cached terrain diagnostics after a full terrain upload. */
    public void finishTerrain() {
        double mn = Double.MAX_VALUE, mx = -Double.MAX_VALUE;
        int count = 0;
        for (int i = 0; i < valid.length; i++) {
            if (!valid[i]) continue;
            count++;
            mn = Math.min(mn, groundY[i]);
            mx = Math.max(mx, groundY[i]);
        }
        validCells = count;
        minGround = count > 0 ? mn : Double.NaN;
        maxGround = count > 0 ? mx : Double.NaN;
    }

    /**
     * Adds a downward impinging jet at a ground position. In the shallow layer a vertical
     * downdraft becomes a radial wall jet: air is pushed outward with a smooth Gaussian profile,
     * and the same footprint feeds a small direct lift source for dust directly under the jet.
     *
     * @param wx      world x of the impingement point
     * @param wz      world z of the impingement point
     * @param radius  characteristic radius in blocks (sigma of the jet)
     * @param strength peak radial speed in blocks/s
     */
    public void addDownwash(double wx, double wz, double radius, double strength) {
        if (strength <= 0 || radius <= 0.05) return;
        double fx = wx - centerX, fz = wz - centerZ;
        double rmax = radius * 2.7;
        double sigma2 = radius * radius;
        int ix0 = Math.max(0, (int) Math.floor(fx / cell + (n - 1) * 0.5 - rmax / cell));
        int ix1 = Math.min(n - 1, (int) Math.ceil(fx / cell + (n - 1) * 0.5 + rmax / cell));
        int iz0 = Math.max(0, (int) Math.floor(fz / cell + (n - 1) * 0.5 - rmax / cell));
        int iz1 = Math.min(n - 1, (int) Math.ceil(fz / cell + (n - 1) * 0.5 + rmax / cell));
        for (int iz = iz0; iz <= iz1; iz++) {
            double dz = worldZ(iz) - wz;
            for (int ix = ix0; ix <= ix1; ix++) {
                int idx = ix + iz * n;
                if (!valid[idx]) continue;
                double dx = worldX(ix) - wx;
                double d2 = dx * dx + dz * dz;
                if (d2 > rmax * rmax) continue;
                double fall = Math.exp(-d2 / (2.0 * sigma2));
                double d = Math.sqrt(d2);
                double nx = d > cell * 0.08 ? dx / d : 0.0;
                double nz = d > cell * 0.08 ? dz / d : 0.0;
                // A tiny rotational wobble avoids a mathematical singularity at the exact eye.
                if (nx == 0 && nz == 0) {
                    nx = Math.cos((wx + wz) * 3.1);
                    nz = Math.sin((wx + wz) * 3.1);
                }
                double kick = strength * fall * Math.min(1.0, d / (radius * 0.22)) * IMPULSE;
                u[idx] += (float) (nx * kick);
                v[idx] += (float) (nz * kick);
                liftSource[idx] += (float) (strength * fall * 0.55);
            }
        }
    }

    /** Adds a ground-parallel jet (wing-tip wake, deflected flow, forward-flight wash). */
    public void addJet(double wx, double wz, double dirX, double dirZ, double radius, double strength) {
        double len = Math.hypot(dirX, dirZ);
        if (len < 1e-5 || strength <= 0 || radius <= 0.05) return;
        dirX /= len; dirZ /= len;
        int ix0 = Math.max(0, (int) Math.floor((wx - radius * 2.6 - centerX) / cell + (n - 1) * 0.5));
        int ix1 = Math.min(n - 1, (int) Math.ceil((wx + radius * 2.6 - centerX) / cell + (n - 1) * 0.5));
        int iz0 = Math.max(0, (int) Math.floor((wz - radius * 2.6 - centerZ) / cell + (n - 1) * 0.5));
        int iz1 = Math.min(n - 1, (int) Math.ceil((wz + radius * 2.6 - centerZ) / cell + (n - 1) * 0.5));
        double rmax = radius * 2.6, sigma2 = radius * radius;
        for (int iz = iz0; iz <= iz1; iz++) {
            double dz = worldZ(iz) - wz;
            for (int ix = ix0; ix <= ix1; ix++) {
                int idx = ix + iz * n;
                if (!valid[idx]) continue;
                double dx = worldX(ix) - wx;
                double d2 = dx * dx + dz * dz;
                if (d2 > rmax * rmax) continue;
                double fall = Math.exp(-d2 / (2.0 * sigma2));
                u[idx] += (float) (dirX * strength * fall * IMPULSE);
                v[idx] += (float) (dirZ * strength * fall * IMPULSE);
                liftSource[idx] += (float) (strength * fall * 0.28);
            }
        }
    }

    /**
     * A ground strike: a ring-shaped outflow plus a central lift source. Used for touch-down,
     * take-off and poised wing pulses so the first frame already has a coherent air wave instead
     * of waiting for the solver to build one cell by cell.
     */
    public void addImpact(double wx, double wz, double radius, double strength) {
        if (strength <= 0 || radius <= 0.05) return;
        double rmax = radius * 2.6;
        int ix0 = Math.max(0, (int) Math.floor((wx - rmax - centerX) / cell + (n - 1) * 0.5));
        int ix1 = Math.min(n - 1, (int) Math.ceil((wx + rmax - centerX) / cell + (n - 1) * 0.5));
        int iz0 = Math.max(0, (int) Math.floor((wz - rmax - centerZ) / cell + (n - 1) * 0.5));
        int iz1 = Math.min(n - 1, (int) Math.ceil((wz + rmax - centerZ) / cell + (n - 1) * 0.5));
        double sigma = radius * 0.52;
        for (int iz = iz0; iz <= iz1; iz++) {
            double dz = worldZ(iz) - wz;
            for (int ix = ix0; ix <= ix1; ix++) {
                int idx = ix + iz * n;
                if (!valid[idx]) continue;
                double dx = worldX(ix) - wx;
                double d = Math.hypot(dx, dz);
                if (d > rmax) continue;
                double band = Math.exp(-((d - radius) * (d - radius)) / (2.0 * sigma * sigma));
                double d2 = d * d;
                double core = Math.exp(-d2 / (2.0 * (radius * 0.55) * (radius * 0.55)));
                double nx = d > 1e-4 ? dx / d : 0.0, nz = d > 1e-4 ? dz / d : 0.0;
                double kick = strength * band * IMPULSE;
                u[idx] += (float) (nx * kick);
                v[idx] += (float) (nz * kick);
                liftSource[idx] += (float) (strength * (band * 0.8 + core * 0.5));
            }
        }
    }

    /** Adds a uniform horizontal wind (used for apparent wind when the grid follows a flyer). */
    public void addUniformFlow(double windX, double windZ) {
        if (windX == 0 && windZ == 0) return;
        for (int i = 0; i < u.length; i++) {
            if (!valid[i]) continue;
            u[i] += (float) (windX * WIND_IMPULSE);
            v[i] += (float) (windZ * WIND_IMPULSE);
        }
    }

    /** Advances the solver by dt seconds. Call once per simulation tick. */
    public void step(double dt, double timeSec, float turbulence) {
        if (validCells == 0) {
            totalDust = maxSpeed = meanRadius = maxRadius = 0;
            return;
        }
        dt = Math.min(Math.max(dt, 0.008), 0.066);
        // 1. Vorticity confinement (Fedkiw et al. 2001; as in GPU Gems 3): counter numerical
        //    smearing and let shear layers roll up into billows instead of a smooth pancake.
        computeCurl();
        applyVorticityConfinement((float) dt);

        // 2. Semi-Lagrangian self-advection of velocity.
        advectVelocity((float) dt);

        // 3. Surface drag + speed cap. This is where the "too fast / too far" failure is bounded:
        //    no matter how hard a wing beats, ground air never exceeds MAX_SPEED and loses ~55%
        //    of its speed each second to turbulent friction.
        float damp = (float) Math.exp(-AIR_DAMP * dt);
        for (int i = 0; i < u.length; i++) {
            if (!valid[i]) { u[i] = 0; v[i] = 0; continue; }
            float ux = u[i] * damp, vz = v[i] * damp;
            float sp = (float) Math.hypot(ux, vz);
            if (sp > MAX_SPEED) {
                float s = MAX_SPEED / sp;
                ux *= s; vz *= s;
            }
            u[i] = ux; v[i] = vz;
        }

        // 4. Pressure projection enforces incompressibility, which converts the radial wall jet
        //    into an expanding ring with a raised front and a calmer eye.
        project((float) dt);

        // 5. Divergence-free curl-noise turbulence (Bridson et al. 2007), stronger where the
        //    local flow is fast so still air stays calm and dusty fronts roil into clumps.
        addCurlNoise(timeSec, turbulence, (float) dt);

        // 6. Advect dust density with the final velocity field.
        advectDensity((float) dt);

        // 7. Dust lifting (saltation threshold) + settling/dilution.
        float decay = (float) Math.exp(-dt / DUST_LIFE);
        float sum = 0, maxSp = 0;
        double sumR = 0, maxR = 0;
        double cx = centerX, cz = centerZ;
        double wR = 0, wG = 0, wB = 0, wSum = 0;
        for (int iz = 0; iz < n; iz++) {
            for (int ix = 0; ix < n; ix++) {
                int i = ix + iz * n;
                if (!valid[i]) { density[i] = 0; liftSource[i] = 0; continue; }
                float sp = (float) Math.hypot(u[i], v[i]);
                if (sp > maxSp) maxSp = sp;
                float thr = threshold[i];
                float excess = Math.max(0f, sp - thr) / thr;
                float erode = erodibility[i];
                // Saltation-like threshold response: negligible below the threshold, steep once
                // the surface wind clearly exceeds it. This keeps a light wash light and prevents
                // distant/edge cells from saturating the whole window.
                float shear = erode * (float) (0.58 * Math.pow(excess, 1.7));
                float d = density[i] * decay;
                if (shear > 0 || liftSource[i] > 0) {
                    d += (float) (dt * (DUST_GAIN * shear + LIFT_GAIN * liftSource[i]));
                    if (d > MAX_DENSITY) d = MAX_DENSITY;
                }
                density[i] = d;
                liftSource[i] = 0;
                if (d > 0.015f) {
                    double wx = worldX(ix) - cx, wz = worldZ(iz) - cz;
                    double r = Math.hypot(wx, wz);
                    sum += d; sumR += d * r;
                    if (d > 0.06f && r > maxR) maxR = r;
                    int c = color[i];
                    double w = d;
                    wR += ((c >> 16) & 255) * w; wG += ((c >> 8) & 255) * w; wB += (c & 255) * w;
                    wSum += w;
                }
            }
        }
        totalDust = sum;
        maxSpeed = maxSp;
        meanRadius = sum > 1e-5 ? sumR / sum : 0;
        maxRadius = maxR;
        if (wSum > 1e-4) {
            averageColor = ((int) Math.round(wR / wSum) << 16) | ((int) Math.round(wG / wSum) << 8)
                    | (int) Math.round(wB / wSum);
        } else {
            averageColor = PALE;
        }
    }

    // ---- solver internals -----------------------------------------------------------------

    private void computeCurl() {
        float inv = (float) (0.5 / cell);
        for (int iz = 0; iz < n; iz++) {
            for (int ix = 0; ix < n; ix++) {
                int i = ix + iz * n;
                if (!valid[i]) { curl[i] = 0; curlMag[i] = 0; continue; }
                int xm = ix > 0 && valid[i - 1] ? i - 1 : i;
                int xp = ix < n - 1 && valid[i + 1] ? i + 1 : i;
                int zm = iz > 0 && valid[i - n] ? i - n : i;
                int zp = iz < n - 1 && valid[i + n] ? i + n : i;
                float dvdx = (v[xp] - v[xm]) * inv;
                float dudz = (u[zp] - u[zm]) * inv;
                curl[i] = dvdx - dudz;
                curlMag[i] = Math.abs(curl[i]);
            }
        }
    }

    private void applyVorticityConfinement(float dt) {
        if (VORTICITY <= 0) return;
        float inv = (float) (0.5 / cell);
        for (int iz = 1; iz < n - 1; iz++) {
            for (int ix = 1; ix < n - 1; ix++) {
                int i = ix + iz * n;
                if (!valid[i]) continue;
                float gx = (curlMag[i + 1] - curlMag[i - 1]) * inv;
                float gz = (curlMag[i + n] - curlMag[i - n]) * inv;
                float gl = (float) Math.hypot(gx, gz);
                if (gl < 1e-4f) continue;
                gx /= gl; gz /= gl;
                float w = curl[i];
                // N = (gx, gz), omega is out of plane: N x omega = (-gz*w, gx*w)
                float fx = VORTICITY * (float) cell * (-gz) * w;
                float fz = VORTICITY * (float) cell * (gx) * w;
                float fx2 = fx * dt, fz2 = fz * dt;
                if (Float.isFinite(fx2)) u[i] += fx2;
                if (Float.isFinite(fz2)) v[i] += fz2;
            }
        }
    }

    private void advectVelocity(float dt) {
        System.arraycopy(u, 0, uTmp, 0, u.length);
        System.arraycopy(v, 0, vTmp, 0, v.length);
        float scale = (float) (dt / cell);
        for (int iz = 0; iz < n; iz++) {
            for (int ix = 0; ix < n; ix++) {
                int i = ix + iz * n;
                if (!valid[i]) continue;
                float sx = ix - uTmp[i] * scale;
                float sz = iz - vTmp[i] * scale;
                u[i] = sampleVelocity(uTmp, sx, sz);
                v[i] = sampleVelocity(vTmp, sx, sz);
            }
        }
    }

    private float sampleVelocity(float[] field, float fx, float fz) {
        int x0 = (int) Math.floor(fx), z0 = (int) Math.floor(fz);
        float tx = fx - x0, tz = fz - z0;
        float acc = 0, wsum = 0;
        for (int k = 0; k < 4; k++) {
            int x = x0 + (k & 1), z = z0 + (k >> 1);
            if (x < 0 || x >= n || z < 0 || z >= n) continue;
            int idx = x + z * n;
            if (!valid[idx]) continue;
            float w = ((k & 1) == 0 ? 1 - tx : tx) * ((k >> 1) == 0 ? 1 - tz : tz);
            acc += field[idx] * w; wsum += w;
        }
        return wsum > 1e-5f ? acc / wsum : 0f;
    }

    private void project(float dt) {
        float inv = (float) (1.0 / cell);
        for (int iz = 0; iz < n; iz++) {
            for (int ix = 0; ix < n; ix++) {
                int i = ix + iz * n;
                if (!valid[i]) { divergence[i] = 0; pressure[i] = 0; continue; }
                float ux = ix < n - 1 && valid[i + 1] ? u[i + 1] : 0f;
                float uz = iz < n - 1 && valid[i + n] ? v[i + n] : 0f;
                divergence[i] = (ux - u[i] + uz - v[i]) * inv;
                pressure[i] = 0f;
            }
        }
        // Boundary pressure stays zero (open domain) so outgoing radial waves can leave the window.
        for (int it = 0; it < PRESSURE_ITERS; it++) {
            for (int iz = 1; iz < n - 1; iz++) {
                for (int ix = 1; ix < n - 1; ix++) {
                    int i = ix + iz * n;
                    if (!valid[i]) continue;
                    float sum = 0; int cnt = 0;
                    if (valid[i - 1]) { sum += pressure[i - 1]; cnt++; }
                    if (valid[i + 1]) { sum += pressure[i + 1]; cnt++; }
                    if (valid[i - n]) { sum += pressure[i - n]; cnt++; }
                    if (valid[i + n]) { sum += pressure[i + n]; cnt++; }
                    if (cnt == 0) continue;
                    // Neumann if all sides solid: keep previous pressure; otherwise solve Poisson.
                    float target = (sum - divergence[i] * (float) cell * (float) cell) / Math.max(cnt, 1);
                    pressure[i] = 0.5f * pressure[i] + 0.5f * target;
                }
            }
        }
        float coef = dt / (2f * (float) cell);
        for (int iz = 1; iz < n - 1; iz++) {
            for (int ix = 1; ix < n - 1; ix++) {
                int i = ix + iz * n;
                if (!valid[i]) continue;
                float pl = valid[i - 1] ? pressure[i - 1] : pressure[i];
                float pr = valid[i + 1] ? pressure[i + 1] : pressure[i];
                float pz0 = valid[i - n] ? pressure[i - n] : pressure[i];
                float pz1 = valid[i + n] ? pressure[i + n] : pressure[i];
                u[i] -= coef * (pr - pl);
                v[i] -= coef * (pz1 - pz0);
            }
        }
    }

    /**
     * Divergence-free turbulence: velocity = curl(psi) where psi is a time-varying multi-octave
     * potential. In 2D that is (dpsi/dz, -dpsi/dx). Because it is a curl, it cannot inflate or
     * deflate the flow; it only stirs it into eddies/rolls.
     */
    private void addCurlNoise(double timeSec, float turbulence, float dt) {
        if (turbulence <= 0.001f) return;
        float eps = 0.12f;
        float baseAmp = turbulence * 0.17f;
        for (int iz = 1; iz < n - 1; iz++) {
            double wz = worldZ(iz);
            for (int ix = 1; ix < n - 1; ix++) {
                int i = ix + iz * n;
                if (!valid[i]) continue;
                double wx = worldX(ix);
                double p0 = potential(wx, wz, timeSec);
                double dpx = (potential(wx + eps, wz, timeSec) - potential(wx - eps, wz, timeSec)) / (2 * eps);
                double dpz = (potential(wx, wz + eps, timeSec) - potential(wx, wz - eps, timeSec)) / (2 * eps);
                float sp = (float) Math.hypot(u[i], v[i]);
                float amp = baseAmp * (0.35f + 0.65f * Math.min(1f, sp / 2.2f));
                // The dt factor keeps the noise as a velocity forcing rather than an impulse;
                // a mild relaxation prevents it accumulating energy indefinitely.
                u[i] += (float) (amp * dpz) * (0.35f + 1.65f * dt);
                v[i] += (float) (-amp * dpx) * (0.35f + 1.65f * dt);
                float sp2 = (float) Math.hypot(u[i], v[i]);
                if (sp2 > MAX_SPEED) {
                    float s = MAX_SPEED / sp2;
                    u[i] *= s; v[i] *= s;
                }
            }
        }
    }

    private static double potential(double x, double z, double t) {
        // Two incommensurate octaves; the inner sine warps the phase so eddies don't look tiled.
        double a = Math.sin(x * 0.85 + t * 0.55 + 1.45 * Math.sin(z * 0.72 - t * 0.38));
        double b = 0.55 * Math.sin(z * 1.65 - t * 0.83 + 1.25 * Math.sin(x * 1.25 + t * 0.47));
        double c = 0.30 * Math.sin((x + z) * 2.35 + t * 0.67 + 0.9 * Math.sin((x - z) * 1.9));
        return a + b + c;
    }

    private void advectDensity(float dt) {
        System.arraycopy(density, 0, densityTmp, 0, density.length);
        float scale = (float) (dt / cell);
        for (int iz = 0; iz < n; iz++) {
            for (int ix = 0; ix < n; ix++) {
                int i = ix + iz * n;
                if (!valid[i]) { density[i] = 0; continue; }
                float sx = ix - u[i] * scale;
                float sz = iz - v[i] * scale;
                density[i] = sampleDensityField(densityTmp, sx, sz);
            }
        }
    }

    private float sampleDensityField(float[] field, float fx, float fz) {
        int x0 = (int) Math.floor(fx), z0 = (int) Math.floor(fz);
        float tx = fx - x0, tz = fz - z0;
        float acc = 0, wsum = 0;
        for (int k = 0; k < 4; k++) {
            int x = x0 + (k & 1), z = z0 + (k >> 1);
            if (x < 0 || x >= n || z < 0 || z >= n) continue;
            int idx = x + z * n;
            if (!valid[idx]) continue;
            float w = ((k & 1) == 0 ? 1 - tx : tx) * ((k >> 1) == 0 ? 1 - tz : tz);
            acc += field[idx] * w; wsum += w;
        }
        return wsum > 1e-5f ? acc : 0f;
    }

    // ---- sampling for renderers ------------------------------------------------------------

    public float sampleDensity(double wx, double wz) {
        if (validCells == 0) return 0f;
        double fx = (wx - centerX) / cell + (n - 1) * 0.5;
        double fz = (wz - centerZ) / cell + (n - 1) * 0.5;
        if (fx < 0 || fz < 0 || fx > n - 1 || fz > n - 1) return 0f;
        int x0 = (int) fx, z0 = (int) fz;
        int x1 = Math.min(x0 + 1, n - 1), z1 = Math.min(z0 + 1, n - 1);
        float tx = (float) (fx - x0), tz = (float) (fz - z0);
        float d00 = valid[x0 + z0 * n] ? density[x0 + z0 * n] : 0f;
        float d10 = valid[x1 + z0 * n] ? density[x1 + z0 * n] : 0f;
        float d01 = valid[x0 + z1 * n] ? density[x0 + z1 * n] : 0f;
        float d11 = valid[x1 + z1 * n] ? density[x1 + z1 * n] : 0f;
        float a = d00 + (d10 - d00) * tx;
        float b = d01 + (d11 - d01) * tx;
        return a + (b - a) * tz;
    }

    public float sampleSpeed(double wx, double wz) {
        if (validCells == 0) return 0f;
        double fx = (wx - centerX) / cell + (n - 1) * 0.5;
        double fz = (wz - centerZ) / cell + (n - 1) * 0.5;
        int ix = (int) Math.round(fx), iz = (int) Math.round(fz);
        if (ix < 0 || iz < 0 || ix >= n || iz >= n) return 0f;
        int i = ix + iz * n;
        return valid[i] ? (float) Math.hypot(u[i], v[i]) : 0f;
    }

    /** Ground height of the nearest valid cell, or NaN when this column has no surface. */
    public float sampleGround(double wx, double wz) {
        double fx = (wx - centerX) / cell + (n - 1) * 0.5;
        double fz = (wz - centerZ) / cell + (n - 1) * 0.5;
        int ix = (int) Math.round(fx), iz = (int) Math.round(fz);
        if (ix < 0 || iz < 0 || ix >= n || iz >= n) return Float.NaN;
        int i = ix + iz * n;
        return valid[i] ? groundY[i] : Float.NaN;
    }
}