package utility;

import agent.Agent;
import agent.Body;
import compartment.AgentContainer;
import referenceLibrary.AspectRef;
import shape.Shape;
import spatialRegistry.SpatialMap;
import surface.Voxel;

import java.util.*;

/**
 * 2D/3D distance-map and detachment-region generator.
 */
public class DistanceMapper
{

    public enum Metric
    {
        /** Approximate neighbor propagation: orthogonal = 1, planar diagonal = sqrt(2). */
        APPROXIMATE,
        /** Exact Euclidean distance to the nearest seed coordinate (periodic-aware). */
        EUCLIDEAN
    }

    public static final class RegionMaps
    {
        /** Distance map as a SpatialMap<Double> (replaces double[] generatorRegionMap). */
        public final SpatialMap<Double> regionMap;
        /** 1 for occupied voxels adjacent to at least one unoccupied voxel; 0 otherwise. */
        public final SpatialMap<Integer> agentBoundaryMap; // todo: build full distance map for future use

        public RegionMaps(SpatialMap<Double> regionMap, SpatialMap<Integer> agentBoundaryMap)
        {
            this.regionMap = regionMap;
            this.agentBoundaryMap = agentBoundaryMap;
        }
    }

    public static final class Config
    {
        public final int[] dimensions;
        public final boolean[] periodic;
        public final double voxelSize;
        /** Optional physical cutoff. Negative or NaN means unbounded. */
        public final double layerThickness;
        public final Metric metric;
        public final boolean centerPoint;

        public Config(int[] dimensions, boolean[] periodic, double voxelSize)
        {
            this(dimensions, periodic, voxelSize, -1.0, Metric.APPROXIMATE, true);
        }

        public Config(
                int[] dimensions,
                boolean[] periodic,
                double voxelSize,
                double layerThickness,
                Metric metric,
                boolean centerPoint)
        {
            this.dimensions = Arrays.copyOf(dimensions, dimensions.length);
            this.periodic = periodic != null
                    ? Arrays.copyOf(periodic, periodic.length)
                    : new boolean[dimensions.length];
            if (voxelSize <= 0.0 || !Double.isFinite(voxelSize))
                throw new IllegalArgumentException("voxelSize must be positive and finite.");
            this.voxelSize = voxelSize;
            this.layerThickness = layerThickness;
            this.metric = metric != null ? metric : Metric.APPROXIMATE;
            this.centerPoint = centerPoint;
        }
    }

    private static final double SQRT_2 = Math.sqrt(2.0);

    private final Config config;
    private final int[] strides;
    private final int totalCells;

    public DistanceMapper(Config config)
    {
        this.config = config;
        this.strides = computeStrides(config.dimensions);
        int total = 1;
        for (int d : config.dimensions)
        {
            if (d <= 0)
                throw new IllegalArgumentException("All dimensions must be > 0.");
            total *= d;
        }
        this.totalCells = total;
    }

    public static int[] dimsFromLengths(double[] lengths, double voxelSize)
    {
        int[] dims = new int[lengths.length];
        for (int i = 0; i < lengths.length; i++)
        {
            double ratio = lengths[i] / voxelSize;
            long rounded = Math.round(ratio);
            dims[i] = (Math.abs(ratio - rounded) < 1e-9)
                    ? (int) rounded
                    : (int) Math.ceil(ratio);
        }
        return dims;
    }

    public double[] voxelCenter(int[] coord)
    {
        int numDim = config.dimensions.length;
        if (coord == null || coord.length != numDim)
            throw new IllegalArgumentException(
                    "coord must have length " + numDim);

        double[] center = new double[numDim];
        for (int i = 0; i < numDim; i++)
        {
            center[i] = (coord[i] + 0.5) * config.voxelSize;
        }
        return center;
    }

    public static SpatialMap<List<Agent>> collectOccupiedVoxelCoords(
            AgentContainer agents,
            double voxelSize,
            boolean centerpoint)
    {
        SpatialMap<List<Agent>> occupiedAgents = new SpatialMap<>();
        if (agents == null || agents.getShape() == null || voxelSize <= 0.0)
            return occupiedAgents;

        agents.refreshSpatialRegistry();
        Shape shape = agents.getShape();
        int[] dims = dimsFromLengths(shape.getDimensionLengths(), voxelSize);
        int numDim = Math.min(shape.getNumberOfDimensions(), dims.length);
        double[] baseOrigin = new double[numDim];

        int[] coords = new int[numDim];
        collectOccupiedRecursive(agents, shape, dims, baseOrigin, voxelSize, 0, coords, centerpoint, occupiedAgents);
        return occupiedAgents;
    }

    private static void collectOccupiedRecursive(
            AgentContainer agents,
            Shape shape,
            int[] dims,
            double[] baseOrigin,
            double voxelSize,
            int axis,
            int[] coords,
            boolean centerpoint,
            SpatialMap<List<Agent>> occupiedAgents)
    {
        int numDim = coords.length;
        if (axis == numDim)
        {
            double[] min = new double[numDim];
            double[] max = new double[numDim];
            for (int i = 0; i < numDim; i++)
            {
                min[i] = baseOrigin[i] + coords[i] * voxelSize;
                max[i] = min[i] + voxelSize;
            }

            Voxel box = new Voxel(min, max);
            List<Agent> found = agents.treeSearch(box.boundingBox(shape));
            if (found != null && !found.isEmpty())
            {
                if( centerpoint) {
                    for( Agent a : found)
                        if ( box.contains(((Body) a.get(AspectRef.agentBody)).getCenter(shape),true))
                            occupiedAgents.put(coords.clone(), new LinkedList<>(found));
                }
                else
                    occupiedAgents.put(coords.clone(), new LinkedList<>(found));
            }
            return;
        }

        for (int i = 0; i < dims[axis]; i++)
        {
            coords[axis] = i;
            collectOccupiedRecursive(agents, shape, dims, baseOrigin, voxelSize, axis + 1, coords, false, occupiedAgents);
        }
    }

    public double[] computeDistanceMap(List<int[]> seedCoords)
    {
        double[] dist = new double[totalCells];
        Arrays.fill(dist, Double.POSITIVE_INFINITY);

        List<int[]> validSeeds = new ArrayList<>();
        for (int[] c : seedCoords)
        {
            int[] wrapped = wrapCoord(c);
            if (wrapped != null)
            {
                dist[toIndex(wrapped)] = 0.0;
                validSeeds.add(wrapped);
            }
        }

        if (validSeeds.isEmpty())
            return dist;

        if (config.metric == Metric.EUCLIDEAN)
            computeExactEuclidean(dist, validSeeds);
        else
            computeApproximateEuclidean(dist, validSeeds);

        return dist;
    }

    /**
     * Builds both:
     * - regionMap: SpatialMap<Double> of the computed distance map
     * - agentDistMap: SpatialMap<Integer> with 1 for occupied voxels adjacent
     *   to at least one unoccupied voxel, and 0 otherwise.
     */
    public RegionMaps computeRegionMaps(
            SpatialMap<List<Agent>> occupiedAgents,
            boolean includeDiagonalsForEdge)
    {
        List<int[]> seedCoords = new ArrayList<>();
        Set<Integer> occupiedIndices = new HashSet<>();

        if (occupiedAgents != null)
        {
            for (int[] c : occupiedAgents.keySetNumeric())
            {
                List<Agent> agentsAtVoxel = occupiedAgents.get(c);
                if (agentsAtVoxel == null || agentsAtVoxel.isEmpty())
                    continue;

                int[] wrapped = wrapCoord(c);
                if (wrapped != null)
                {
                    occupiedIndices.add(toIndex(wrapped));
                    seedCoords.add(wrapped);
                }
            }
        }

        double[] distances = computeDistanceMap(seedCoords);

        SpatialMap<Double> regionMap = new SpatialMap<>();
        SpatialMap<Integer> agentBoundaryMap = new SpatialMap<>();

        int dimsLen = config.dimensions.length;
        int[] coord = new int[dimsLen];

        for (int idx = 0; idx < totalCells; idx++)
        {
            fromIndex(idx, coord);
            int[] key = coord.clone();
            regionMap.put(key, distances[idx]);

            int state;
            if (!occupiedIndices.contains(idx))
            {
                state = 0;
            }
            else if (hasEmptyNeighbor(coord, occupiedIndices, includeDiagonalsForEdge))
            {
                state = 1;
                agentBoundaryMap.put(key, state);
            }
            else
            {
                state = 2;
                agentBoundaryMap.put(key, state);
            }

        }

        return new RegionMaps(regionMap, agentBoundaryMap);
    }

    public void saveBoundaryMapSvg(
            SpatialMap<Integer> agentBoundaryMap,
            java.nio.file.Path outputPath,
            int cellSizePx,
            int zSlice) throws java.io.IOException
    {
        if (config.dimensions.length < 2)
            throw new IllegalArgumentException("At least 2 dimensions are required for SVG export.");
        if (cellSizePx <= 0)
            throw new IllegalArgumentException("cellSizePx must be > 0.");

        int widthCells = config.dimensions[0];
        int heightCells = config.dimensions[1];
        boolean is3D = config.dimensions.length >= 3;

        // 0 = empty (white), 1 = boundary (black), 2 = deeper/interior (gray)
        int[][] stateGrid = new int[widthCells][heightCells];

        if (agentBoundaryMap != null)
        {
            for (int[] coord : agentBoundaryMap.keySetNumeric())
            {
                if (coord == null || coord.length < 2)
                    continue;

                Integer val = agentBoundaryMap.get(coord);
                if (val == null || (val != 1 && val != 2))
                    continue;

                int x = coord[0];
                int y = coord[1];
                if (x < 0 || x >= widthCells || y < 0 || y >= heightCells)
                    continue;

                if (is3D && zSlice >= 0)
                {
                    if (coord.length < 3 || coord[2] != zSlice)
                        continue;
                }

                // Prioritize boundary (1) over interior (2) when projecting 3D slices
                if (val == 1)
                    stateGrid[x][y] = 1;
                else if (stateGrid[x][y] != 1)
                    stateGrid[x][y] = 2;
            }
        }

        int svgWidth = widthCells * cellSizePx;
        int svgHeight = heightCells * cellSizePx;

        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" ")
                .append("width=\"").append(svgWidth).append("\" ")
                .append("height=\"").append(svgHeight).append("\" ")
                .append("viewBox=\"0 0 ").append(svgWidth).append(" ").append(svgHeight).append("\">\n");

        // Background for empty voxels (0)
        sb.append("  <rect x=\"0\" y=\"0\" width=\"").append(svgWidth)
                .append("\" height=\"").append(svgHeight).append("\" fill=\"#ffffff\"/>\n");

        for (int x = 0; x < widthCells; x++)
        {
            for (int y = 0; y < heightCells; y++)
            {
                int state = stateGrid[x][y];
                if (state == 0)
                    continue;

                String fill = (state == 1) ? "#000000" : "#888888";
                int px = x * cellSizePx;
                int py = (heightCells - 1 - y) * cellSizePx;

                sb.append("  <rect x=\"").append(px)
                        .append("\" y=\"").append(py)
                        .append("\" width=\"").append(cellSizePx)
                        .append("\" height=\"").append(cellSizePx)
                        .append("\" fill=\"").append(fill).append("\"/>\n");
            }
        }

        sb.append("</svg>\n");

        if (outputPath.getParent() != null)
            java.nio.file.Files.createDirectories(outputPath.getParent());

        java.nio.file.Files.writeString(outputPath, sb.toString(), java.nio.charset.StandardCharsets.UTF_8);
    }

    private boolean hasEmptyNeighbor(int[] coord, Set<Integer> occupiedIndices, boolean includeDiagonals)
    {
        int dimsLen = config.dimensions.length;
        int[] delta = new int[dimsLen];
        return checkNeighborRecursive(coord, delta, 0, false, occupiedIndices, includeDiagonals);
    }

    private boolean checkNeighborRecursive(
            int[] coord,
            int[] delta,
            int axis,
            boolean nonZeroSeen,
            Set<Integer> occupiedIndices,
            boolean includeDiagonals)
    {
        int dimsLen = config.dimensions.length;
        if (axis == dimsLen)
        {
            if (!nonZeroSeen)
                return false;

            int nonZeroCount = 0;
            for (int d : delta)
                if (d != 0)
                    nonZeroCount++;

            if (!includeDiagonals && nonZeroCount > 1)
                return false;

            int[] neighbor = new int[dimsLen];
            for (int i = 0; i < dimsLen; i++)
                neighbor[i] = coord[i] + delta[i];

            int[] wrapped = wrapCoord(neighbor);
            if (wrapped == null)
                return false; // Domain wall treated as occupied; change to continue if walls shouldn't count

            return !occupiedIndices.contains(toIndex(wrapped));
        }

        for (int step = -1; step <= 1; step++)
        {
            delta[axis] = step;
            if (checkNeighborRecursive(
                    coord,
                    delta,
                    axis + 1,
                    nonZeroSeen || (step != 0),
                    occupiedIndices,
                    includeDiagonals))
            {
                return true;
            }
        }
        return false;
    }

    private void computeApproximateEuclidean(double[] dist, List<int[]> seeds)
    {
        boolean hasCutoff = config.layerThickness > 0.0 && Double.isFinite(config.layerThickness);
        double maxSteps = hasCutoff ? (config.layerThickness / config.voxelSize) : Double.POSITIVE_INFINITY;

        Queue<int[]> queue = new ArrayDeque<>(seeds);
        int dimsLen = config.dimensions.length;

        while (!queue.isEmpty())
        {
            int[] coords = queue.poll();
            double current = dist[toIndex(coords)];
            if (current > maxSteps)
                continue;

            for (int dim = 0; dim < dimsLen; dim++)
            {
                for (int delta : new int[]{-1, 1})
                {
                    int[] neighbor = Arrays.copyOf(coords, dimsLen);
                    neighbor[dim] += delta;
                    int[] wrapped = wrapCoord(neighbor);
                    if (wrapped == null)
                        continue;

                    double nextStep = current + 1.0;
                    if (nextStep <= maxSteps && relax(dist, wrapped, nextStep, queue))
                    {
                        pushPlanarDiagonals(wrapped, dim, current + SQRT_2, maxSteps, dist, queue);
                    }
                }
            }
        }

        for (int i = 0; i < totalCells; i++)
        {
            if (Double.isFinite(dist[i]))
                dist[i] *= config.voxelSize;
        }
    }

    private void pushPlanarDiagonals(
            int[] baseWrapped,
            int dim,
            double diagStep,
            double maxSteps,
            double[] dist,
            Queue<int[]> queue)
    {
        if (diagStep > maxSteps)
            return;

        int dimsLen = config.dimensions.length;
        int otherDim = -1;
        if (dim > 0)
            otherDim = dim - 1;
        else if (dimsLen > 2)
            otherDim = dimsLen - 1;

        if (otherDim < 0)
            return;

        for (int delta : new int[]{-1, 1})
        {
            int[] diag = Arrays.copyOf(baseWrapped, dimsLen);
            diag[otherDim] += delta;
            int[] wrapped = wrapCoord(diag);
            if (wrapped != null)
                relax(dist, wrapped, diagStep, queue);
        }
    }

    private void computeExactEuclidean(double[] dist, List<int[]> seeds)
    {
        double cutoff = config.layerThickness > 0.0 && Double.isFinite(config.layerThickness)
                ? config.layerThickness
                : Double.POSITIVE_INFINITY;
        int dimsLen = config.dimensions.length;

        int[] coord = new int[dimsLen];
        for (int idx = 0; idx < totalCells; idx++)
        {
            fromIndex(idx, coord);
            double bestSq = Double.POSITIVE_INFINITY;

            for (int[] seed : seeds)
            {
                double sumSq = 0.0;
                for (int d = 0; d < dimsLen; d++)
                {
                    double diff = Math.abs(coord[d] - seed[d]);
                    if (config.periodic[d])
                    {
                        int n = config.dimensions[d];
                        diff = Math.min(diff, n - diff);
                    }
                    double phys = diff * config.voxelSize;
                    sumSq += phys * phys;
                    if (sumSq >= bestSq)
                        break;
                }
                if (sumSq < bestSq)
                    bestSq = sumSq;
            }

            double d = Math.sqrt(bestSq);
            dist[idx] = d <= cutoff ? d : Double.POSITIVE_INFINITY;
        }
    }

    private boolean relax(double[] dist, int[] coord, double candidate, Queue<int[]> queue)
    {
        int idx = toIndex(coord);
        if (candidate < dist[idx])
        {
            dist[idx] = candidate;
            queue.add(coord);
            return true;
        }
        return false;
    }

    private int[] wrapCoord(int[] coords)
    {
        if (coords == null || coords.length != config.dimensions.length)
            return null;
        int[] out = new int[coords.length];
        for (int i = 0; i < coords.length; i++)
        {
            int n = config.dimensions[i];
            int c = coords[i];
            if (c >= 0 && c < n)
            {
                out[i] = c;
            }
            else if (config.periodic[i])
            {
                out[i] = ((c % n) + n) % n;
            }
            else
            {
                return null;
            }
        }
        return out;
    }

    private int toIndex(int[] coord)
    {
        int idx = 0;
        for (int i = 0; i < coord.length; i++)
            idx += coord[i] * strides[i];
        return idx;
    }

    private void fromIndex(int idx, int[] out)
    {
        int rem = idx;
        for (int i = 0; i < out.length; i++)
        {
            out[i] = rem / strides[i];
            rem %= strides[i];
        }
    }

    private static int[] computeStrides(int[] dims)
    {
        int[] strides = new int[dims.length];
        int stride = 1;
        for (int i = dims.length - 1; i >= 0; i--)
        {
            strides[i] = stride;
            stride *= dims[i];
        }
        return strides;
    }
}