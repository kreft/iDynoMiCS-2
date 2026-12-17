package processManager.library;

import java.util.LinkedList;
import java.util.List;

import org.w3c.dom.Element;

import agent.Agent;
import compartment.AgentContainer;
import compartment.Compartment;
import compartment.EnvironmentContainer;
import dataIO.Log;
import dataIO.Log.Tier;
import dataIO.XmlHandler;
import idynomics.Idynomics;
import processManager.ProcessManager;
import referenceLibrary.AspectRef;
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
 */
public class AgentIntroduction extends ProcessManager
{
	/** Aspect name: spawn probability per process step, one per template. */
	public static final String SPAWN_PROB = AspectRef.spawnProbability;

	/** Aspect name (optional): origin label used for the arrivals lounge. */
	public static final String ORIGIN = XmlRef.originAttribute;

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

		/* Agent templates: every <agent> node inside this process node. */
		this._templates.addAll(
				XmlHandler.getElements(xmlElem, XmlRef.agent) );

		/* Spawn probabilities, e.g. class="Double[]" value="0.1,0.1,0.0001" */
		this._spawnProb = this.getDoubleA(SPAWN_PROB);

		if ( this._spawnProb == null ||
				this._spawnProb.length != this._templates.size() )
		{
			Log.out(Tier.CRITICAL, "AgentIntroduction " + this.getName() +
					": number of spawnProb values does not match the number "
					+ "of agent templates (" + this._templates.size() + ").");
		}

		/* Origin name, defaults to this compartment's own name. */
		this._origin = this.isAspect(ORIGIN) ?
				this.getString(ORIGIN) : compartmentName;
	}

	@Override
	protected void internalStep()
	{
		LinkedList<Agent> newAgents = new LinkedList<Agent>();

		for ( int i = 0; i < this._templates.size(); i++ )
		{
			/* One spawn attempt per template per process step. */
			if ( ExtraMath.getUniRandDbl() < this._spawnProb[i] )
			{
				/* Fresh agent built from the template (gets its own id). */
				newAgents.add( new Agent( this._templates.get(i), true ) );
			}
		}

		if ( ! newAgents.isEmpty() )
		{
			Compartment c =
					Idynomics.simulator.getCompartment(this._compartmentName);
			c.acceptAgents(this._origin, newAgents);

			if ( Log.shouldWrite(Tier.NORMAL) )
				Log.out(Tier.NORMAL, this.getName() + " put " +
						newAgents.size() + " new agent(s) in the arrivals "
						+ "lounge of " + this._compartmentName);
		}
	}
}
