package surface;

import java.util.LinkedList;

import org.w3c.dom.Element;

import dataIO.Log;
import dataIO.Log.Tier;
import generalInterfaces.HasBoundingBox;
import settable.Module;
import shape.Shape;
import utility.Helper;
import utility.StandardizedImportMethods;

/**
 * \brief TODO
 * 
 * @author Bastiaan Cockx @BastiaanCockx (baco@env.dtu.dk), DTU, Denmark
 */
public class Voxel extends Surface implements HasBoundingBox {
	
	/**
	 * Lower corner at position 0, higher corner at position 1
	 */
	private Point[] _points = new Point[2];
	private BoundingBox boundingBox = new BoundingBox();

    public Voxel(double[] lower, double[] higher)
    {
    	this.setLower(lower);
    	this.setHigher(higher);
    }
	
	public Voxel(LinkedList<double[]> points)
	{
		//TODO
	}
	
	public Voxel(Element xmlElem)
	{
		if( !Helper.isNullOrEmpty( xmlElem ))
		{
			this._points = StandardizedImportMethods.
					pointImport(xmlElem, this, 2);
		}
	}

    /**
     * Checks whether the given physical location lies within this voxel.
     *
     * @param location coordinates to test
     * @param inclusiveUpper if {@code true}, uses closed bounds {@code [lower, higher]};
     *                       if {@code false}, uses half-open {@code [lower, higher)}
     */
    public boolean contains(double[] location, boolean inclusiveUpper)
    {
        if (location == null || _points[0] == null || _points[1] == null)
            return false;

        double[] lower = getLower();
        double[] higher = getHigher();
        if (lower == null || higher == null
                || location.length != lower.length
                || higher.length != lower.length)
            return false;

        for (int i = 0; i < location.length; i++)
        {
            double v = location[i];
            if (!Double.isFinite(v) || v < lower[i])
                return false;
            if (inclusiveUpper ? (v > higher[i]) : (v >= higher[i]))
                return false;
        }
        return true;
    }
	
	public Module appendToModule(Module modelNode) 
	{
		for (Point p : _points )
			modelNode.add(p.getModule() );
		return modelNode;
	}

	public Type type() {
		return Surface.Type.VOXEL;
	}

	@Override
	public int dimensions() 
	{
		return this._points[0].nDim();
	}
	
	/**
	 * Currently we assume every voxel is on grid en thus never periodic. Also
	 * we do not allow margin
	 */
	public BoundingBox boundingBox(double margin, Shape shape)
	{
		if ( margin != 0.0 && Log.shouldWrite(Tier.CRITICAL) )
			Log.out(Tier.CRITICAL, "WARNING: attempt to create voxel "
					+ "boundingbox with margin, this is currently not "
					+ "supporting, returning voxelnwithout margin.");
		return this.boundingBox(shape);
	}

	public BoundingBox boundingBox(Shape shape)
	{
		return boundingBox .get(getLower(), getHigher());
	}

	public double[] getLower() 
	{
		return _points[0].getPosition();
	}

	public void setLower(double[] lower) 
	{
		this._points[0] = new Point(lower);
	}

	public double[] getHigher() 
	{
		return _points[1].getPosition();
	}

	public void setHigher(double[] higher) 
	{
		this._points[1] = new Point(higher);
	}
}