package com.pacenote.rally.ui

import android.widget.LinearLayout
import com.pacenote.core.game.Garage
import com.pacenote.core.game.Readout
import com.pacenote.core.game.Stages
import com.pacenote.core.game.TimeOfDay
import com.pacenote.core.game.Weather
import com.pacenote.core.session.Session
import com.pacenote.rally.MainActivity
import com.pacenote.rally.R
import com.pacenote.rally.ui.Ui.add

/**
 * The stage, time of day, weather and car for the next run. Whoever is in charge of the
 * session gets arrows; the other player sees the same rows without them.
 */
class SetupPanel(private val activity: MainActivity, into: LinearLayout, private val session: () -> Session?) {
    private val stage = Ui.Chooser(activity, R.string.setup_stage) { by ->
        session()?.let { it.selectStage(wrap(it.stageIndex + by, Stages.all.size)) }
    }
    private val time = Ui.Chooser(activity, R.string.setup_time) { by ->
        session()?.let { it.selectTime(TimeOfDay.entries[wrap(it.setup.time.ordinal + by, TimeOfDay.entries.size)]) }
    }
    private val weather = Ui.Chooser(activity, R.string.setup_weather) { by ->
        session()?.let { it.selectWeather(Weather.entries[wrap(it.setup.weather.ordinal + by, Weather.entries.size)]) }
    }
    private val car = Ui.Chooser(activity, R.string.setup_car) { by ->
        session()?.let { it.selectCar(wrap(it.setup.car + by, Garage.cars.size)) }
    }

    init {
        into.add(stage.view)
        into.add(time.view, top = 6f)
        into.add(weather.view, top = 6f)
        into.add(car.view, top = 6f)
    }

    fun refresh() {
        val s = session() ?: return
        val mine = s.inCharge && s.screen == Session.Screen.LOBBY
        val st = s.stage
        val best = activity.bestTimes.of(st.index)
        val note = st.summary + "\n" + (
            if (best != null) activity.getString(R.string.best_time, Readout.stageTime(best))
            else activity.getString(R.string.best_none)
            )
        stage.show(st.name, note, mine)
        time.show(activity.resources.getStringArray(R.array.times)[s.setup.time.ordinal], null, mine)
        weather.show(activity.resources.getStringArray(R.array.weathers)[s.setup.weather.ordinal], null, mine)
        car.show(Garage.car(s.setup.car).name, null, mine)
    }

    companion object {
        fun wrap(value: Int, size: Int): Int = ((value % size) + size) % size
    }
}
