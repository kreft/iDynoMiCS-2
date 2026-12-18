package processManager.library;

import java.util.LinkedList;
import java.util.List;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import agent.Agent;
import compartment.AgentContainer;
import compartment.Compartment;
import compartment.EnvironmentContainer;
import dataIO.Log;
import dataIO.Log.Tier;
import idynomics.Idynomics;
import processManager.ProcessManager;
import referenceLibrary.XmlRef;
import utility.ExtraMath;

/**
 * \brief Very simple process that introduces new agents into a compartment.
 *
 * <p>Every time this process steps (every timerStepSize), each agent template
 * gets one chance to spawn a new agent, with the probability given at the
 * same position in the spawnProb list. New agents are not added to the
 * compartment directly: they are put in the compartment's arrivals lounge,
 * under the origin name given by the "origin" aspect (default: the name of
 * this compartment). An arrival process in the same compartment (e.g.
 * AgentsArriveInChemostat) that lists that origin in its originNames picks
 * them up at the start of the next global time step.</p>
 *
 * <p>An agent template may carry vector (plasmid) agents in a nested
 * &lt;vectors&gt; block. Those nested &lt;agent&gt; nodes belong to their host
 * template and are never treated as templates in their own right.</p>
 */
public class AgentIntroduction extends ProcessManager
{
	/** Aspect name: spawn probability per process step, one per template. */
	public static final String SPAWN_PROB = "spawnProb";

	/** Aspect name (optional): origin label used for the arrivals lounge. */
	public static final String ORIGIN = "origin";

	/** The agent templates, as read from the protocol file. */
	protected List<Element> _templates = new LinkedList<Element>();

	/** Spawn probability per process step, same order as _templates. */
	protected double[] _spawnProb;

	/** Origin name under which new agents are put in the arrivals lounge. */
	protected String _origin;

	@Override
	public void init(Element xmlElem, EnvironmentContainer environment,
			AgentContainer agents, String compartmentName)
	{
		super.init(xmlElem, environment, agents, compartmentName);

		/* Agent templates: only the <agent> nodes that are DIRECT children of
		 * this process node. A plain descendant search would also return the
		 * vector (plasmid) agents nested inside an <agent>'s <vectors> block,
		 * which are part of their host template, not templates themselves. */
		this._templates.addAll( getChildAgents(xmlElem) );

		/* Spawn probabilities, e.g. class="Double[]" value="0.1,0.1,0.0001" */
		this._spawnProb = this.getDoubleA(SPAWN_PROB);

		if ( this._spawnProb == null ||
				this._spawnProb.length != this._templates.size() )
		{
			Log.out(Tier.CRITICAL, "AgentIntroduction " + this.getName() +
					": number of spawnProb values (" + ( this._spawnProb == null
					? 0 : this._spawnProb.length ) + ") does not match the "
					+ "number of agent templates (" + this._templates.size()
					+ "). Only the first " + this.usableTemplateCount()
					+ " template(s) will be used.");
		}

		/* Origin name, defaults to this compartment's own name. */
		this._origin = this.isAspect(ORIGIN) ?
				this.getString(ORIGIN) : compartmentName;
	}

	/**
	 * \brief The <agent> elements that are direct children of the given node.
	 *
	 * @param parent Process node from the protocol file.
	 * @return Agent templates, in document order; nested agents excluded.
	 */
	private static List<Element> getChildAgents(Element parent)
	{
		List<Element> out = new LinkedList<Element>();
		NodeList children = parent.getChildNodes();
		for ( int i = 0; i < children.getLength(); i++ )
		{
			Node child = children.item(i);
			if ( child.getNodeType() == Node.ELEMENT_NODE &&
					child.getNodeName().equals(XmlRef.agent) )
			{
				out.add( (Element) child );
			}
		}
		return out;
	}

	/**
	 * \brief Number of templates that have a matching spawn probability.
	 *
	 * @return Templates safe to use this step.
	 */
	private int usableTemplateCount()
	{
		if ( this._spawnProb == null )
			return 0;
		return Math.min( this._templates.size(), this._spawnProb.length );
	}

	@Override
	protected void internalStep()
	{
		LinkedList<Agent> newAgents = new LinkedList<Agent>();

		/* Guard against a spawnProb/template mismatch rather than letting it
		 * throw an ArrayIndexOutOfBoundsException mid-simulation. */
		int nTemplates = this.usableTemplateCount();

		for ( int i = 0; i < nTemplates; i++ )
		{
			/* One spawn attempt per template per process step. */
			if ( ExtraMath.getUniRandDbl() < this._spawnProb[i] )
			{
				/* Fresh agent built from the template (gets its own id).
				 * Any <vectors> block in the template is part of that
				 * template, so the host arrives with its plasmid(s). */
				newAgents.add( new Agent( this._templates.get(i), true ) );
			}
		}

		if ( ! newAgents.isEmpty() )
		{
			Compartment c =
					Idynomics.simulator.getCompartment(this._compartmentName);
			c.acceptAgents(this._origin, newAgents);

			if ( Log.shouldWrite(Tier.EXPRESSIVE) )
				Log.out(Tier.EXPRESSIVE, this.getName() + " put " +
						newAgents.size() + " new agent(s) in the arrivals "
						+ "lounge of " + this._compartmentName);
		}
	}
}