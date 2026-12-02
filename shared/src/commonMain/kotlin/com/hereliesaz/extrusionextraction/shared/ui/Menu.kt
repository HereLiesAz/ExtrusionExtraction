package com.hereliesaz.extrusionextraction.shared

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** A section label: tracked caps, a heading to assistive tech, nothing else. */
@Composable
internal fun Section(title:String) {
    Text(title.uppercase(),Modifier.padding(top=EeSpace.gap).semantics { heading() },color=EeColor.Secondary,style=MaterialTheme.typography.titleSmall)
}

/** The corner menu: how the model is made, where it is made, and the files it needs. It takes the stage on a phone and
 * sits beside it on a wide window; the person never reads it to find out what to do next, that is the Hero's word.
 */
@Composable
internal fun MenuPanel(ws:Workspace,desktop:Boolean,colabApi:Boolean,onClose:()->Unit,modifier:Modifier=Modifier) {
    Column(modifier.background(EeColor.Surface).verticalScroll(rememberScrollState()).padding(horizontal=EeSpace.gutter,vertical=EeSpace.gap),
        verticalArrangement=Arrangement.spacedBy(EeSpace.gap)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text(Copy.MENU.uppercase(),Modifier.weight(1f).semantics { heading() },style=MaterialTheme.typography.titleSmall,color=EeColor.Text)
            GlyphButton(Glyph.CLOSE,onClose,"Close menu")
        }
        Section(Copy.ENGINE)
        Segments(listOf(false,true),ws.colabEngine,{ ws.colabEngine=it },{ if(it) Copy.COLAB else Copy.LOCAL },Copy.ENGINE,busy=ws.busy)
        if(ws.colabEngine) {
            Section(Copy.COLAB)
            Segments(ColabStep.entries,ws.colabStep,{ ws.colabStep=it },{ it.caps },"Colab step")
            TouchSwitchRow(ws.colabTemplate,{ if(!ws.busy) ws.colabTemplate=it },Copy.HUMANOID)
            TouchSwitchRow(ws.colabLearned,{ if(!ws.busy) ws.colabLearned=it },Copy.SKINTOKENS)
            if(colabApi) ColabApiSection(ws)
        }
        Section(Copy.MESH_DETAIL)
        Segments(MeshDetail.entries,ws.detail,ws::chooseDetail,{ it.caps },Copy.MESH_DETAIL,busy=ws.busy)
        TouchSwitchRow(ws.outlineSubject,ws::chooseOutline,Copy.OUTLINE)
        if(ws.images.size>1) {
            Section("References")
            QuietAct("Play or stop the reference views",if(ws.playing) "Stop" else "Play",{ ws.playing=!ws.playing;ws.showMesh=false },Modifier.fillMaxWidth())
        }
        Section(Copy.FILES)
        FileRow("Depth model",ws.installed,ws::importModel,ws.busy)
        FileRow("Outline model",ws.outlineInstalled,ws::importOutline,ws.busy)
        if(ws.nativeReady) FileRow("Rig model",ws.learnedReady,ws::importLearned,ws.busy)
        else ws.nativeIssue?.let { Text(it,color=EeColor.FailureText,style=MaterialTheme.typography.bodySmall) }
        val notes=ws.session?.notes.orEmpty()
        if(notes.isNotEmpty()) {
            Section("Notes")
            notes.forEach { Text(it,style=MaterialTheme.typography.bodySmall,color=EeColor.Text) }
        }
    }
}

@Composable
private fun FileRow(name:String,present:Boolean,onImport:()->Unit,busy:Boolean) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(EeSpace.gap)) {
        Column(Modifier.weight(1f)) {
            Text(name,style=MaterialTheme.typography.bodyMedium)
            Text(if(present) "Present" else "Absent",style=MaterialTheme.typography.labelMedium,color=EeColor.Secondary)
        }
        QuietAct("Import $name from a file","Import",onImport,busy=busy)
    }
}

/** The Google-authorized path. Hidden unless the host app turns it on: it needs a client that has not shipped. */
@Composable
private fun ColabApiSection(ws:Workspace) {
    Section("Colab API")
    QuietAct("Authorize Google for Colab transfers",if(ws.colabTransfer==null) "Authorize" else "Refresh runtimes",ws::authorize,Modifier.fillMaxWidth(),busy=ws.busy)
    if(ws.colabTransfer!=null) {
        QuietAct("Disconnect the Colab API","Disconnect",ws::disconnect,Modifier.fillMaxWidth(),busy=ws.busy)
        ws.colabRuntimes.forEach { runtime ->
            Segments(listOf(runtime),ws.colabRuntime,{ ws.chooseRuntime(it) },{ it.name+" · "+it.description },"Runtime")
        }
        OutlinedTextField(value=ws.colabCode,onValueChange=ws::typeCode,singleLine=true,isError=ws.codeLooksWrong,
            label={ Text("Pairing code") },supportingText={ if(ws.codeLooksWrong) Text("${Workspace.PAIRING_CODE_LENGTH} characters, not ${ws.colabCode.length}") },
            colors=OutlinedTextFieldDefaults.colors(focusedBorderColor=EeColor.Emphasis,unfocusedBorderColor=EeColor.Border,
                errorBorderColor=EeColor.Failure,errorSupportingTextColor=EeColor.FailureText,errorLabelColor=EeColor.FailureText))
        if(ws.colabRuntime!=null && ws.colabCode.length==Workspace.PAIRING_CODE_LENGTH) QuietAct("Verify the pairing code","Pair",ws::pair,Modifier.fillMaxWidth(),busy=ws.busy)
        ws.colabSnapshot?.let { s ->
            Text("${s.state.label}. ${s.detail}",style=MaterialTheme.typography.bodySmall)
            if(s.cancelRequested && s.state!=ColabJobState.CANCELLED) Text("Stop requested.",style=MaterialTheme.typography.bodySmall)
        }
        if(ws.paired) {
            QuietAct("Refresh the notebook status","Refresh",ws::refreshNotebook,Modifier.fillMaxWidth(),busy=ws.busy)
            if(ws.colabSnapshot?.canSubmit==true) QuietAct("Send the reference job to the notebook","Send",ws::sendJob,Modifier.fillMaxWidth(),busy=ws.busy)
            if(ws.colabSnapshot?.canCancel==true) QuietAct("Request cancellation of the notebook job","Stop job",ws::cancelNotebookJob,Modifier.fillMaxWidth(),busy=ws.busy)
            if(ws.colabSnapshot?.resultAvailable==true) QuietAct("Retrieve the completed notebook result","Retrieve",ws::retrieve,Modifier.fillMaxWidth(),busy=ws.busy)
        }
    }
}
