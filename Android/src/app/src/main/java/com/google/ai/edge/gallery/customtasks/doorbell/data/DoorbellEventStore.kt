/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.ai.edge.gallery.customtasks.doorbell.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** A saved visitor session. New video clips are shared MediaStore items, referenced by URI. */
@Entity(tableName = "doorbell_events")
data class DoorbellEvent(
  @PrimaryKey val id: String,
  val startedAtMillis: Long,
  val endedAtMillis: Long? = null,
  val languageTag: String = "en-US",
  val visitorTranscript: String = "",
  val assistantTranscript: String = "",
  val appearanceDescription: String = "",
  /** Retained for existing records; new Doorbell events save video only. */
  val photoPath: String? = null,
  /** MediaStore URI for new clips; older records can contain an app-private file path. */
  val videoPath: String? = null,
)

@Dao
interface DoorbellEventDao {
  @Query("SELECT * FROM doorbell_events ORDER BY startedAtMillis DESC")
  fun observeAll(): Flow<List<DoorbellEvent>>

  @Query("SELECT * FROM doorbell_events WHERE id = :id LIMIT 1")
  suspend fun get(id: String): DoorbellEvent?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(event: DoorbellEvent)

  @Update suspend fun update(event: DoorbellEvent)

  @Delete suspend fun delete(event: DoorbellEvent)
}

@Database(entities = [DoorbellEvent::class], version = 1, exportSchema = false)
abstract class DoorbellDatabase : RoomDatabase() {
  abstract fun events(): DoorbellEventDao
}
