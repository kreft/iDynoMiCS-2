package processManager.library;

import agent.Agent;
import analysis.quantitative.Raster;
import boundary.Boundary;
import boundary.spatialLibrary.BiofilmBoundaryLayer;
import compartment.AgentContainer;
import compartment.Compartment;
import compartment.EnvironmentContainer;
import dataIO.Log;
import org.w3c.dom.Element;
import processManager.ProcessDeparture;
import referenceLibrary.AspectRef;
import spatialRegistry.SpatialMap;
import utility.DistanceMapper;
import utility.ExtraMath;
import utility.Helper;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedList;
import java.util.List;

/**
 * \brief agent detachment based scaled by quadratic distance from substratum
 * 
 * @author Bastiaan Cockx @BastiaanCockx.
 *
 */
public class QuadraticAgentDetachment extends ProcessDeparture
{
	
	private String DETACHMENT_RATE = AspectRef.detachmentRate;
	private String RASTER_SCALE = AspectRef.rasterScale;
	private String REGION_DEPTH = AspectRef.regionDepth;

	private double _detachmentRate;
	private double _rasterScale;
	private int _regionDepth;
    private int debug_out = 0;
	
	@Override
	public void init( Element xmlElem, EnvironmentContainer environment, 
				AgentContainer agents, String compartmentName)
	{
		super.init(xmlElem, environment, agents, compartmentName);

		/* FIXME replace with obtain value as they are case dependent */
		this._detachmentRate = this.isAspect(DETACHMENT_RATE) ? this.getDouble( DETACHMENT_RATE ) : 1.0;
		
		this._rasterScale = this.isAspect(RASTER_SCALE) ? this.getDouble( RASTER_SCALE ) : 1.0 ;
		
		this._regionDepth = this.isAspect(REGION_DEPTH) ? this.getInt( REGION_DEPTH ) : 10;
	}
	
	/**
	 *
	 * We only consider removal from the biofilm surface and refer to this as 
	 * detachment.
	 * @return
	 */
	@Override
	protected LinkedList<Agent> agentsDepart()
	{

        List<Agent> agentList;
        LinkedList<Agent> handledAgents = new LinkedList<Agent>();
        LinkedList<Agent> departingAgents = new LinkedList<Agent>();

        /*
            Setup of distance mapper
         */
        Compartment comp = this._agents._compartment;
        int[] dims = DistanceMapper.dimsFromLengths(
                this._agents.getShape().getDimensionLengths(), this._rasterScale);

        DistanceMapper.Config cfg = new DistanceMapper.Config(
                dims,
                comp.getShape().getIsCyclicNaturalOrder(),
                this._rasterScale,
                this._regionDepth * this._rasterScale, // or -1.0 if you want unbounded distances
                DistanceMapper.Metric.APPROXIMATE, // or EUCLIDEAN
                false
        );
        DistanceMapper mapper = new DistanceMapper(cfg);

        SpatialMap<List<Agent>> occupiedAgents =
                DistanceMapper.collectOccupiedVoxelCoords(this._agents, this._rasterScale, true);

        DistanceMapper.RegionMaps maps = mapper.computeRegionMaps(occupiedAgents, true);
        SpatialMap<Integer> agentBoundaryMap = maps.agentBoundaryMap;
        SpatialMap<Double> regionMap = maps.regionMap;

//      visual output for debugging
//        try {
//            mapper.saveBoundaryMapSvg(maps.agentBoundaryMap, Path.of("debug/boundary_" + debug_out++ + ".svg"), 3, -1);
//        } catch (IOException e) {
//            throw new RuntimeException(e);
//        }

        /*
            Determine orientation of biofilm
         */
        int biofilmDim = -1;
        int biofilmBoundaryExtreme = -1;

        for( Boundary b : this._agents.getShape().getAllBoundaries()) {
            if(b instanceof BiofilmBoundaryLayer ) {
                biofilmDim = ((BiofilmBoundaryLayer) b).getDimName().dimNum();
                biofilmBoundaryExtreme = ((BiofilmBoundaryLayer) b).getExtreme();
            }
        }

        if (biofilmBoundaryExtreme == -1 || biofilmDim == -1)
        {
            Log.out(Log.Tier.CRITICAL,this.getClass().getSimpleName() + " did not find a setup " + BiofilmBoundaryLayer.class.getSimpleName());
            return departingAgents; // return empty list
        }

		for( int[] vox : agentBoundaryMap.keySetNumeric() )
		{
			if (agentBoundaryMap.get( vox ).equals( 1 ) ) // if this is 1 the voxel must contain at least 1 agent
			{
                double thickness = mapper.voxelCenter( vox )[biofilmDim]; // todo: measure from other extreme if biofilmboundryExtreme = 0
                agentList = occupiedAgents.get(vox);
				double e = Math.exp( ( - this.getTimeStepSize() *
						this._detachmentRate * // detachment rate per agent!
                        // how do we implement a detachment rate per area? We could implement a detachment rate per voxel, but that would lower the removal changes for agents in densely populated voxels!
                        // or we could calculate the domain area and based on that calculate how many agents should be removed in a certain timestep? And then increase this for higher biofilms??
                        // _rasterScale * _rasterScale * // area of the voxel, meaning larger exposed surface area (rough surface will result in more detachment (because we have more surface voxels).
                        thickness * thickness ) // quadratic detachment
                ); // work in progress: *_regionDepth / regionMap.get( vox )

                //todo: scale with voxel volume!??
				for ( Agent a : agentList )
				{
					if( !handledAgents.contains( a ) )
					{
						handledAgents.add( a );
						if( ExtraMath.getUniRandDbl() > e )
						{
                            Log.out(Log.Tier.EXPRESSIVE, "detachment");
							departingAgents.add(a);
						}
					}
				}
			}
		}
		
		return departingAgents;
	}
}