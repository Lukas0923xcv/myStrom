package com.serverlukas.mystrom.ui.common

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.patrykandpatrick.vico.compose.cartesian.CartesianChartHost
import com.patrykandpatrick.vico.compose.cartesian.Zoom
import com.patrykandpatrick.vico.compose.cartesian.axis.HorizontalAxis
import com.patrykandpatrick.vico.compose.cartesian.axis.VerticalAxis
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.compose.cartesian.data.columnSeries
import com.patrykandpatrick.vico.compose.cartesian.data.lineSeries
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberColumnCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoZoomState
import com.patrykandpatrick.vico.compose.common.ProvideVicoTheme
import com.patrykandpatrick.vico.compose.m3.common.rememberM3VicoTheme

/**
 * Power over time. [xs] are in units of [xStep] (e.g. minutes or hours from
 * the start), labels are drawn every [labelEvery] steps. The chart is fitted
 * to the width; there is no scrolling inside a scrolling screen.
 */
@Composable
fun LineChart(
    xs: List<Double>,
    ys: List<Double>,
    xLabel: (Double) -> String,
    yLabel: (Double) -> String,
    modifier: Modifier = Modifier,
    xStep: Double = 1.0,
    labelEvery: Int = 1,
    height: Dp = 200.dp,
) {
    val producer = remember { CartesianChartModelProducer() }
    LaunchedEffect(xs, ys) {
        producer.runTransaction { lineSeries { series(xs, ys) } }
    }
    val currentX by rememberUpdatedState(xLabel)
    val currentY by rememberUpdatedState(yLabel)
    ProvideVicoTheme(rememberM3VicoTheme()) {
        CartesianChartHost(
            chart = rememberCartesianChart(
                rememberLineCartesianLayer(),
                startAxis = VerticalAxis.rememberStart(
                    valueFormatter = remember { CartesianValueFormatter { _, v, _ -> currentY(v) } },
                ),
                bottomAxis = HorizontalAxis.rememberBottom(
                    valueFormatter = remember { CartesianValueFormatter { _, v, _ -> currentX(v) } },
                    itemPlacer = remember(labelEvery) { HorizontalAxis.ItemPlacer.aligned(spacing = { labelEvery }) },
                ),
                getXStep = { _, _, _ -> xStep },
            ),
            modelProducer = producer,
            scrollState = rememberVicoScrollState(scrollEnabled = false),
            zoomState = rememberVicoZoomState(zoomEnabled = false, initialZoom = Zoom.Content),
            modifier = modifier.fillMaxWidth().height(height),
        )
    }
}

/** One column per bucket (day, month); [labels] has one entry per column. */
@Composable
fun ColumnChart(
    values: List<Double>,
    labels: List<String>,
    yLabel: (Double) -> String,
    modifier: Modifier = Modifier,
    labelEvery: Int = 1,
    height: Dp = 200.dp,
) {
    val producer = remember { CartesianChartModelProducer() }
    LaunchedEffect(values) {
        producer.runTransaction { columnSeries { series(values) } }
    }
    val currentLabels by rememberUpdatedState(labels)
    val currentY by rememberUpdatedState(yLabel)
    ProvideVicoTheme(rememberM3VicoTheme()) {
        CartesianChartHost(
            chart = rememberCartesianChart(
                rememberColumnCartesianLayer(),
                startAxis = VerticalAxis.rememberStart(
                    valueFormatter = remember { CartesianValueFormatter { _, v, _ -> currentY(v) } },
                ),
                bottomAxis = HorizontalAxis.rememberBottom(
                    valueFormatter = remember {
                        CartesianValueFormatter { _, v, _ -> currentLabels.getOrNull(v.toInt()) ?: "" }
                    },
                    itemPlacer = remember(labelEvery) { HorizontalAxis.ItemPlacer.aligned(spacing = { labelEvery }) },
                ),
            ),
            modelProducer = producer,
            scrollState = rememberVicoScrollState(scrollEnabled = false),
            zoomState = rememberVicoZoomState(zoomEnabled = false, initialZoom = Zoom.Content),
            modifier = modifier.fillMaxWidth().height(height),
        )
    }
}
